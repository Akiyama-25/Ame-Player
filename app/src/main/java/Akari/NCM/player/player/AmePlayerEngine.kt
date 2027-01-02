package Akari.NCM.player.player

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AudioQualityClassifier
import Akari.NCM.player.core.InfinitePlayMode
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaybackState
import Akari.NCM.player.core.PlayerController
import Akari.NCM.player.core.PlayerState
import Akari.NCM.player.core.PlaylistSourceType
import Akari.NCM.player.core.QualityLevel
import Akari.NCM.player.core.RepeatMode
import Akari.NCM.player.data.LocalAudioFileInspector
import Akari.NCM.player.data.NcmDataSource
import Akari.NCM.player.data.PlayableMediaDTO
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.deviceDisplayName
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import kotlin.math.pow
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.flac.FlacExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds

import Akari.NCM.player.MainActivity
import Akari.NCM.player.core.LyricLine
import Akari.NCM.player.core.LyricSource
import Akari.NCM.player.core.UsbDeviceDetails
import Akari.NCM.player.core.loudness.EbuR128Calculator
import Akari.NCM.player.core.loudness.LoudnessData
import Akari.NCM.player.core.loudness.LoudnessNormalizationState
import Akari.NCM.player.core.loudness.LoudnessSource
import Akari.NCM.player.data.LocalMediaMetadataHelper
import Akari.NCM.player.data.LoudnessManager
import Akari.NCM.player.data.LyricResult
import Akari.NCM.player.data.LyricsManager
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.core.eq.AudioDeviceEqProfile
import Akari.NCM.player.core.eq.AudioOutputDevice
import Akari.NCM.player.core.eq.AutoEqDeviceSwitchPlanner
import Akari.NCM.player.core.eq.EqBand
import Akari.NCM.player.core.eq.EqCatalogSource
import Akari.NCM.player.core.eq.EqMode
import Akari.NCM.player.core.eq.EqOutputRouteStatus
import Akari.NCM.player.core.eq.EqPrefs
import Akari.NCM.player.core.eq.EqResponseCalculator
import Akari.NCM.player.core.eq.EqState
import Akari.NCM.player.core.eq.GraphicEqDefaults
import Akari.NCM.player.core.eq.HeadphoneMatchEngine
import Akari.NCM.player.core.eq.ManualEqStyle
import Akari.NCM.player.core.eq.NativeEqBridge
import Akari.NCM.player.core.eq.OpraHeadphonePreset
import Akari.NCM.player.core.eq.OpraRepository
import Akari.NCM.player.core.eq.SquigTargetCurve
import Akari.NCM.player.core.eq.SquiglinkRepository
import Akari.NCM.player.core.eq.UserEqPreset
import Akari.NCM.player.data.UserSessionManager
import Akari.NCM.player.data.UsbAudioManager
import Akari.NCM.player.player.island.IslandLiveNotificationManager
import okhttp3.OkHttpClient
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.os.PowerManager
import android.os.SystemClock
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Size
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@UnstableApi
@Singleton
class AmePlayerEngine @Inject constructor(
    private val context: Context,
    private val ncmApi: NcmApi,
    private val usbAudioManager: UsbAudioManager,
    private val sessionManager: UserSessionManager
) : PlayerState, PlayerController {

    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    val islandManager = IslandLiveNotificationManager(context)
    private val lyricsManager = LyricsManager(context, ncmApi)
    private val playHistoryReporter = NeteasePlayHistoryReporter(
        scope = scope,
        cookieProvider = { sessionManager.getCookie() },
        deviceNameProvider = { deviceDisplayName(context) },
        isNetworkAvailable = ::isNetworkAvailableForScrobble,
        pendingStore = SharedPrefsPendingScrobbleStore(context)
    ).apply {
        setEnabled(ThemePrefs.neteaseScrobbleEnabled)
    }

    private fun isNetworkAvailableForScrobble(): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val activeNetwork = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && (
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                )
        }.getOrDefault(true)
    }
    val loudnessManager = LoudnessManager(context, ncmApi)
    val loudnessAudioProcessor = LoudnessAudioProcessor().apply {
        // 完整三级架构下，Tier 3 保持保守正增益上限 + Look-ahead 非对称 AGC + Freeze Gate，
        // 仅当 Tier 1 元数据或 Tier 2 11×3s / 全曲扫描完成时通过 handoffToStaticGain 锁定静态增益。
        allowStreamingAutoLock = false
    }
    var usbAudioSink: com.decent.usbaudio.UsbAudioSink? = null

    private val _loudnessState = MutableStateFlow(
        LoudnessNormalizationState(
            isEnabled = ThemePrefs.volumeNormalizationEnabled,
            targetLufs = ThemePrefs.effectiveTargetLoudnessLufs,
            isNegativeGainOnly = ThemePrefs.loudnessNegativeGainOnly
        )
    )
    override val loudnessState: StateFlow<LoudnessNormalizationState> = _loudnessState.asStateFlow()

    val parametricEqAudioProcessor = ParametricEqAudioProcessor()
    private val opraRepository = OpraRepository()
    private val squiglinkRepository = SquiglinkRepository()
    private val _eqState = MutableStateFlow(EqState())
    override val eqState: StateFlow<EqState> = _eqState.asStateFlow()

    val listenTogetherManager = ListenTogetherManager(
        scope = scope,
        ncmApi = ncmApi,
        sessionManager = sessionManager,
        engineBridge = object : ListenTogetherEngineBridge {
            override fun currentMedia(): PlayableMedia? = _currentMedia.value
            override fun currentPlaylist(): List<PlayableMedia> = _playlist.value
            override fun playlistSourceType(): PlaylistSourceType = _playlistSourceType.value
            override fun isPlaying(): Boolean = _isPlaying.value
            override fun currentPositionMs(): Long = runCatching {
                exoPlayer.currentPosition.coerceAtLeast(0L)
            }.getOrDefault(_currentPositionMs.value)
            override fun durationMs(): Long = _durationMs.value
            override fun isUsbBitPerfectActive(): Boolean = this@AmePlayerEngine.isUsbBitPerfectActive()
            override fun applyRemotePlayTrack(
                media: PlayableMedia.Online,
                positionMs: Long,
                shouldPlay: Boolean
            ) {
                load(media)
                if (positionMs > 0L) {
                    seekTo(positionMs)
                }
                if (shouldPlay) play() else pause(immediate = true)
            }
            override fun applyRemotePlaylist(
                items: List<PlayableMedia.Online>,
                targetSongId: String?,
                positionMs: Long,
                shouldPlay: Boolean
            ) {
                val startIdx = targetSongId?.let { id -> items.indexOfFirst { it.id == id } }
                    ?.takeIf { it >= 0 } ?: 0
                loadPlaylist(items, startIdx, PlaylistSourceType.ONLINE)
                if (positionMs > 0L) {
                    seekTo(positionMs)
                }
                if (shouldPlay) play() else pause(immediate = true)
            }
            override fun applyRemotePlayPause(shouldPlay: Boolean) {
                if (shouldPlay) play() else pause(immediate = true)
            }
            override fun applyRemoteSeek(positionMs: Long) {
                seekTo(positionMs)
            }
        }
    )

    override val listenTogetherState: StateFlow<Akari.NCM.player.core.together.ListenTogetherUiState>
        get() = listenTogetherManager.state

    override fun listenTogetherCallbacks(): Akari.NCM.player.core.together.ListenTogetherCallbacks =
        listenTogetherManager.callbacks
    private var opraFetchJob: Job? = null
    private var squigFitJobA: Job? = null
    private var squigFitJobB: Job? = null
    @Volatile
    private var lastExclusiveEffectiveVol: Float = 1.0f
    private var lastBoundOutputDeviceKey: String? = null

    private var loudnessJob: Job? = null
    private var interTrackWaitJob: Job? = null
    private var prefetchLoudnessJob: Job? = null
    private var persistPlaylistJob: Job? = null

    @Volatile
    private var upcomingAverageLufs: Float? = null

    @Volatile
    private var upcomingPrefetchedCount: Int = 0

    @Volatile
    private var upcomingPrefetchedTotalCount: Int = 0

    @Volatile
    private var isInterTrackWaiting: Boolean = false

    companion object {
        private const val INTER_TRACK_GAP_MS = 1000L

        /**
         * 兼容历史持久化队列：旧版 MainScreen 曾将已同步的网易云歌单保存为 LOCAL。
         * 若队列中存在 Online 曲目，或存在非 NCM 本地曲目却携带 http(s) 云端封面（仅云端匹配写入），
         * 则自动纠正为 ONLINE；纯本地文件夹与本地 .ncm 歌单保持 LOCAL 不受影响。
         */
        internal fun resolveRestoredSourceType(
            savedSource: PlaylistSourceType,
            items: List<PlayableMedia>
        ): PlaylistSourceType {
            if (savedSource != PlaylistSourceType.LOCAL || items.isEmpty()) return savedSource
            val hasOnlineTracks = items.any { it is PlayableMedia.Online }
            val hasCloudMatchedLocalTracks = items.any { media ->
                media is PlayableMedia.LocalNcm &&
                    !media.isNcm &&
                    (media.coverUrl?.startsWith("http://", ignoreCase = true) == true ||
                        media.coverUrl?.startsWith("https://", ignoreCase = true) == true)
            }
            return if (hasOnlineTracks || hasCloudMatchedLocalTracks) {
                PlaylistSourceType.ONLINE
            } else {
                savedSource
            }
        }

        internal fun sanitizeMediaForSource(
            media: PlayableMedia?,
            sourceType: PlaylistSourceType
        ): PlayableMedia? {
            if (sourceType == PlaylistSourceType.LOCAL &&
                media is PlayableMedia.LocalNcm &&
                !media.hasEmbeddedNcmMetadata &&
                !media.coverUrl.isNullOrBlank() &&
                !media.coverUrl.startsWith("file://") &&
                !media.coverUrl.startsWith("content://")
            ) {
                return media.copy(coverUrl = null)
            }
            return media
        }

        /**
         * 读取 ExoPlayer 当前 Timeline 在随机播放模式下的实际遍历顺序（返回原始播放列表索引列表）。
         */
        internal fun computeShuffledOrderIndices(timeline: Timeline): List<Int> {
            val count = timeline.windowCount
            if (count <= 0) return emptyList()
            val result = ArrayList<Int>(count)
            val visited = BooleanArray(count)
            var idx = timeline.getFirstWindowIndex(/* shuffleModeEnabled = */ true)
            while (idx != C.INDEX_UNSET && idx in 0 until count && !visited[idx]) {
                visited[idx] = true
                result.add(idx)
                idx = timeline.getNextWindowIndex(
                    idx,
                    Player.REPEAT_MODE_OFF,
                    /* shuffleModeEnabled = */ true
                )
            }
            if (result.size < count) {
                for (i in 0 until count) {
                    if (!visited[i]) result.add(i)
                }
            }
            return result
        }

        /**
         * 生成一份以 [startIndex] 为首项、其余索引随机打乱的全新随机播放序列。
         */
        internal fun buildShuffledIndicesStartingAt(
            size: Int,
            startIndex: Int,
            random: kotlin.random.Random = kotlin.random.Random.Default
        ): IntArray {
            if (size <= 0) return IntArray(0)
            val safeStart = startIndex.coerceIn(0, size - 1)
            val remaining = ArrayList<Int>((size - 1).coerceAtLeast(0))
            for (i in 0 until size) {
                if (i != safeStart) remaining.add(i)
            }
            remaining.shuffle(random)
            val result = IntArray(size)
            result[0] = safeStart
            for (i in remaining.indices) {
                result[i + 1] = remaining[i]
            }
            return result
        }

        internal fun buildShuffleOrderStartingAt(
            size: Int,
            startIndex: Int,
            random: kotlin.random.Random = kotlin.random.Random.Default
        ): ShuffleOrder {
            val shuffledIndices = buildShuffledIndicesStartingAt(size, startIndex, random)
            return ShuffleOrder.DefaultShuffleOrder(shuffledIndices, random.nextLong())
        }

        internal sealed interface SequentialInsertNextPlan {
            data object AlreadyCurrent : SequentialInsertNextPlan
            data class MoveExisting(
                val fromIndex: Int,
                val toIndex: Int,
                val newCurrentIndex: Int
            ) : SequentialInsertNextPlan
            data class InsertNew(val insertIndex: Int) : SequentialInsertNextPlan
        }

        /**
         * 计算顺序播放/单曲循环模式下“下一首播放”的操作方案：
         * - 若目标已是当前播放曲目，则不重复插入也不打断播放；
         * - 若目标已在队列中，则将其从原位置移动到当前曲目的下一位；
         * - 若目标不在队列中，则插入到当前曲目的下一位。
         */
        internal fun computeSequentialInsertNextPlan(
            playlistIds: List<String>,
            currentIndex: Int,
            targetId: String
        ): SequentialInsertNextPlan {
            if (playlistIds.isEmpty()) return SequentialInsertNextPlan.InsertNew(0)
            val safeCurrent = currentIndex.coerceIn(0, playlistIds.lastIndex)
            if (playlistIds[safeCurrent] == targetId) {
                return SequentialInsertNextPlan.AlreadyCurrent
            }
            val existingIndex = playlistIds.indexOfFirst { it == targetId }
            if (existingIndex < 0) {
                return SequentialInsertNextPlan.InsertNew((safeCurrent + 1).coerceAtMost(playlistIds.size))
            }
            return if (existingIndex < safeCurrent) {
                SequentialInsertNextPlan.MoveExisting(
                    fromIndex = existingIndex,
                    toIndex = safeCurrent,
                    newCurrentIndex = safeCurrent - 1
                )
            } else {
                SequentialInsertNextPlan.MoveExisting(
                    fromIndex = existingIndex,
                    toIndex = safeCurrent + 1,
                    newCurrentIndex = safeCurrent
                )
            }
        }

        /**
         * 在保持原有随机队列相对顺序不变的前提下，将 [targetPlaylistIndex] 移动或插入到
         * [currentPlaylistIndex] 的下一个随机播放位置。
         */
        internal fun computeShuffledOrderForInsertNext(
            currentOrder: List<Int>,
            currentPlaylistIndex: Int,
            targetPlaylistIndex: Int
        ): IntArray {
            if (currentPlaylistIndex == targetPlaylistIndex) {
                return currentOrder.toIntArray()
            }
            val updated = currentOrder.filterTo(ArrayList(currentOrder.size + 1)) { it != targetPlaylistIndex }
            val currentPos = updated.indexOf(currentPlaylistIndex)
            val insertPos = if (currentPos >= 0) {
                (currentPos + 1).coerceAtMost(updated.size)
            } else {
                0
            }
            updated.add(insertPos, targetPlaylistIndex)
            return updated.toIntArray()
        }
    }

    var isLiveIslandEnabled: Boolean
        get() = ThemePrefs.liveIslandEnabled
        set(value) {
            ThemePrefs.liveIslandEnabled = value
            syncIslandState()
        }

    @Volatile
    var isFloatingLyricActive: Boolean = false

    private val _currentLyricState = MutableStateFlow<LyricLine?>(null)
    val currentLyricState: StateFlow<LyricLine?> = _currentLyricState.asStateFlow()

    private val _currentLyricsResult = MutableStateFlow(LyricResult(emptyList(), LyricSource.NONE))
    override val currentLyricsResult: StateFlow<LyricResult> = _currentLyricsResult.asStateFlow()

    private var currentArtworkBitmap: Bitmap? = null
    private var lyricLoadJob: Job? = null
    private var artworkLoadJob: Job? = null
    @Volatile
    private var activeTrackTaskKey: String? = null

    // State flows
    private val _currentMedia = MutableStateFlow<PlayableMedia?>(null)
    override val currentMedia: StateFlow<PlayableMedia?> = _currentMedia.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    override val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _playbackState = MutableStateFlow(PlaybackState.IDLE)
    override val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val _currentPositionMs = MutableStateFlow(0L)
    override val currentPositionMs: StateFlow<Long> = _currentPositionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    override val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _volume = MutableStateFlow(1f)
    override val volume: StateFlow<Float> = _volume.asStateFlow()
    private var systemVolumeRatio: Float = 1f

    private val defaultMusicAudioAttributes = androidx.media3.common.AudioAttributes.Builder()
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .setUsage(C.USAGE_MEDIA)
        .build()

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == "android.media.VOLUME_CHANGED_ACTION") {
                val streamType = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1)
                if (streamType == AudioManager.STREAM_MUSIC) {
                    syncVolumeFromSystem()
                }
            }
        }
    }

    private val volumeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            super.onChange(selfChange)
            syncVolumeFromSystem()
        }
    }

    private var currentFadeMultiplier: Float = 1.0f
    private var fadeJob: Job? = null
    private var isFadingOut: Boolean = false
    private var qualitySwitchJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastNetworkWasWifi: Boolean? = null

    private fun readSystemVolumeRatio(): Float {
        return try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return 1f
            val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (max > 0) (current.toFloat() / max.toFloat()).coerceIn(0f, 1f) else 1f
        } catch (_: Exception) {
            1f
        }
    }

    private fun isUsbBitPerfectActive(): Boolean {
        return usbAudioManager.isExclusiveModeEnabled.value &&
            usbAudioManager.connectedUsbDevice.value != null &&
            (usbAudioManager.usbDeviceDetails.value?.hasPermission == true)
    }

    internal fun computeUsbPreAttenuationLinearGain(): Float {
        val connectedDevice = usbAudioManager.connectedUsbDevice.value
        val details = usbAudioManager.usbDeviceDetails.value
        val deviceName = usbAudioManager.connectedUsbDeviceName.value
            ?: connectedDevice?.productName?.toString()
        if (connectedDevice == null && details == null && deviceName.isNullOrBlank()) return 1.0f
        val attenuationDb = ThemePrefs.resolveUsbPreAttenuationDb(details, deviceName)
        if (attenuationDb >= 0f) return 1.0f
        // 下限 0.01f (-40 dB)，避免将 AudioTrack 增益置 0 触发后台冻结判定
        return 10.0.pow(attenuationDb / 20.0).toFloat().coerceIn(0.01f, 1f)
    }

    internal fun computeExclusiveEffectiveVolume(
        systemVolRatio: Float,
        appVol: Float,
        usbPreLinearGain: Float,
        fadeMultiplier: Float
    ): Float {
        // UsbAudioStream.nativeUsbAudioSetVolume 内部使用二次感知曲线 applied = v * v，
        // 对前置线性增益取平方根，使最终施加到 PCM 的振幅衰减精确匹配所选 dB 值。
        val exclusivePreFactor = kotlin.math.sqrt(usbPreLinearGain.coerceIn(0.01f, 1f))
        return (systemVolRatio * appVol * exclusivePreFactor * fadeMultiplier).coerceIn(0f, 1f)
    }

    private fun applyEffectiveVolume(fadeMultiplier: Float = currentFadeMultiplier) {
        currentFadeMultiplier = fadeMultiplier.coerceIn(0f, 1f)
        val appVol = _volume.value.coerceIn(0f, 1f)
        val isUsbExclusiveActive = usbAudioManager.isExclusiveModeEnabled.value &&
            (usbAudioSink?.isExclusiveStreamActive() == true)
        val usbPreGain = computeUsbPreAttenuationLinearGain()
        val standardEffectiveVol = (appVol * usbPreGain * currentFadeMultiplier).coerceIn(0f, 1f)
        val exclusiveEffectiveVol = computeExclusiveEffectiveVolume(
            systemVolRatio = systemVolumeRatio,
            appVol = appVol,
            usbPreLinearGain = usbPreGain,
            fadeMultiplier = currentFadeMultiplier
        )

        // USB DAC 独占 / Bit-Perfect 模式绕过系统 AudioFlinger，需按系统媒体音量比例与独立 USB 音量衰减驱动独占增益；
        // 标准模式下系统 AudioFlinger 已按 STREAM_MUSIC 衰减，ExoPlayer 仅应用应用内音量、
        // 可选的按 USB 设备前置衰减与淡入淡出系数，避免双重衰减及手机静音时将 AudioTrack 增益置 0。
        lastExclusiveEffectiveVol = exclusiveEffectiveVol
        usbAudioSink?.setExclusiveVolume(exclusiveEffectiveVol)
        exoPlayer.volume = if (isUsbExclusiveActive) 0f else standardEffectiveVol
        updateEqOutputRouteStatus()
    }

    fun syncVolumeFromSystem() {
        systemVolumeRatio = readSystemVolumeRatio()
        applyEffectiveVolume()
    }

    private var fixedRepeatMode: RepeatMode = when (ThemePrefs.playbackRepeatMode) {
        "ONE" -> RepeatMode.ONE
        "ALL" -> RepeatMode.ALL
        else -> RepeatMode.OFF
    }
    private var fixedShuffleEnabled: Boolean = ThemePrefs.playbackShuffleEnabled

    private val _repeatMode = MutableStateFlow(fixedRepeatMode)
    override val repeatMode: StateFlow<RepeatMode> = _repeatMode.asStateFlow()

    private val _shuffleEnabled = MutableStateFlow(fixedShuffleEnabled)
    override val shuffleEnabled: StateFlow<Boolean> = _shuffleEnabled.asStateFlow()

    private val _playlist = MutableStateFlow<List<PlayableMedia>>(emptyList())
    override val playlist: StateFlow<List<PlayableMedia>> = _playlist.asStateFlow()

    private val _shuffledOrderIndices = MutableStateFlow<List<Int>>(emptyList())
    override val shuffledOrderIndices: StateFlow<List<Int>> = _shuffledOrderIndices.asStateFlow()

    private val _currentIndex = MutableStateFlow(0)
    override val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    override val error: StateFlow<String?> = _error.asStateFlow()

    private val _audioFormatInfo = MutableStateFlow(Akari.NCM.player.core.AudioFormatInfo())
    override val audioFormatInfo: StateFlow<Akari.NCM.player.core.AudioFormatInfo> = _audioFormatInfo.asStateFlow()

    override val isUsbExclusiveMode: StateFlow<Boolean> = usbAudioManager.isExclusiveModeEnabled
    override val connectedUsbDeviceName: StateFlow<String?> = usbAudioManager.connectedUsbDeviceName
    override val usbUacVersion: StateFlow<String?> = usbAudioManager.uacVersion
    override val usbDeviceDetails: StateFlow<UsbDeviceDetails?> = usbAudioManager.usbDeviceDetails

    private val _infinitePlayMode = MutableStateFlow<InfinitePlayMode>(InfinitePlayMode.None)
    override val infinitePlayMode: StateFlow<InfinitePlayMode> = _infinitePlayMode.asStateFlow()

    private val _playlistSourceType = MutableStateFlow(PlaylistSourceType.NONE)
    override val playlistSourceType: StateFlow<PlaylistSourceType> = _playlistSourceType.asStateFlow()

    private val _isFetchingRecommendations = MutableStateFlow(false)
    override val isFetchingRecommendations: StateFlow<Boolean> = _isFetchingRecommendations.asStateFlow()

    /** Optional local library matcher so recommended online tracks automatically resolve to local NCM/FLAC files when matched */
    var localTrackMatcher: ((PlayableMedia.Online) -> PlayableMedia)? = null

    private val seenInfiniteTrackIds = ConcurrentHashMap.newKeySet<String>()
    private val fallbackRecommendationPool = mutableListOf<PlayableMedia.Online>()
    private var infiniteStartJob: Job? = null
    private var infinitePrefetchJob: Job? = null

    // Map mediaId to PlayableMedia for quick resolution
    private val mediaMap = ConcurrentHashMap<String, PlayableMedia>()
    private val resolvedUrlCache = ConcurrentHashMap<String, String>()
    private val resolvedDetailsCache = ConcurrentHashMap<String, Akari.NCM.player.api.ResolvedSongUrl>()
    private val activeCacheKeyMap = ConcurrentHashMap<String, String>()
    private val probedDurationCache = ConcurrentHashMap<String, Long>()
    private val localFormatInfoCache = ConcurrentHashMap<String, Akari.NCM.player.core.AudioFormatInfo>()
    private val inflightUrlFetches = ConcurrentHashMap<String, Deferred<Akari.NCM.player.api.ResolvedSongUrl?>>()
    private var localFormatInspectJob: Job? = null
    private var durationProbeJob: Job? = null
    @Volatile
    private var lastUserSeekRealtimeMs: Long = 0L

    @Volatile
    private var isAudioCacheInitialized = false

    // Disk Cache for online audio streaming (500MB max)
    private val audioCache: SimpleCache by lazy {
        isAudioCacheInitialized = true
        val cacheDir = File(context.cacheDir, "online_audio_cache")
        SimpleCache(cacheDir, LeastRecentlyUsedCacheEvictor(500 * 1024 * 1024L))
    }

    @Volatile
    private var isReleased = false

    private val playbackPersistJson = Json { ignoreUnknownKeys = true }

    private var exoPlayer: ExoPlayer

    init {
        EqPrefs.init(context)
        restoreEqStateFromPrefs()
        systemVolumeRatio = readSystemVolumeRatio()
        exoPlayer = createExoPlayer()
        restoreLastPlaybackState()
        startBackgroundObservers()
        recomputeAndApplyEq(persistActiveProfile = false)
    }

    private fun saveLastPlaybackState(savePlaylistItems: Boolean = true) {
        val items = _playlist.value
        if (items.isEmpty()) return
        val idx = _currentIndex.value.coerceIn(0, items.lastIndex)
        val sourceType = _playlistSourceType.value.name
        runCatching {
            ThemePrefs.lastPlaybackIndex = idx
            ThemePrefs.lastPlaybackSourceType = sourceType
        }
        val shouldPersistList = savePlaylistItems || ThemePrefs.lastPlaybackPlaylistJson.isBlank()
        if (!shouldPersistList) return

        val snapshot = items.toList()
        persistPlaylistJob?.cancel()
        persistPlaylistJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val dtos = snapshot.map { PlayableMediaDTO.fromPlayableMedia(it) }
                ThemePrefs.lastPlaybackPlaylistJson = playbackPersistJson.encodeToString(dtos)
            }
        }
    }

    private fun restoreLastPlaybackState() {
        runCatching {
            val rawJson = ThemePrefs.lastPlaybackPlaylistJson
            if (rawJson.isBlank()) return
            val dtos = playbackPersistJson.decodeFromString<List<PlayableMediaDTO>>(rawJson)
            if (dtos.isEmpty()) return
            val items = dtos.map { it.toPlayableMedia() }
            val savedIndex = ThemePrefs.lastPlaybackIndex.coerceIn(0, items.lastIndex)
            val savedSource = runCatching {
                PlaylistSourceType.valueOf(ThemePrefs.lastPlaybackSourceType)
            }.getOrDefault(PlaylistSourceType.NONE)
            val resolvedSource = resolveRestoredSourceType(savedSource, items)
            if (resolvedSource != savedSource) {
                ThemePrefs.lastPlaybackSourceType = resolvedSource.name
                AppLogger.i(
                    "[AME_ONLINE_PLAY]",
                    ">>> Migrated legacy restored playlistSourceType from $savedSource to $resolvedSource (size=${items.size})"
                )
            }

            _playlistSourceType.value = resolvedSource
            mediaMap.clear()
            val mediaItems = items.mapIndexed { index, media ->
                mediaMap[media.id] = media
                buildMediaItem(media, includeLocalArtworkBytes = (index == savedIndex))
            }
            val restoredMedia = items[savedIndex]
            _playlist.value = items
            _currentIndex.value = savedIndex
            _currentMedia.value = sanitizeMediaForSource(restoredMedia, resolvedSource)
            _currentPositionMs.value = 0L
            _durationMs.value = restoredMedia.durationMs
            _isPlaying.value = false
            prepareLoudnessSync(restoredMedia)
            exoPlayer.playWhenReady = false
            exoPlayer.setMediaItems(mediaItems, savedIndex, 0L)
            if (exoPlayer.shuffleModeEnabled && mediaItems.isNotEmpty()) {
                exoPlayer.setShuffleOrder(buildShuffleOrderStartingAt(mediaItems.size, savedIndex))
            }
            refreshShuffledOrderIndices()
            onTrackChanged(restoredMedia)
        }
    }

    private fun refreshShuffledOrderIndices(timeline: Timeline = exoPlayer.currentTimeline) {
        val expectedSize = _playlist.value.size
        if (expectedSize <= 0) {
            if (_shuffledOrderIndices.value.isNotEmpty()) {
                _shuffledOrderIndices.value = emptyList()
            }
            return
        }
        val order = if (!timeline.isEmpty && timeline.windowCount == expectedSize) {
            computeShuffledOrderIndices(timeline)
        } else {
            (0 until expectedSize).toList()
        }
        if (_shuffledOrderIndices.value != order) {
            _shuffledOrderIndices.value = order
        }
    }

    private fun ensureActive() {
        val isDead = isReleased || runCatching {
            val looper = exoPlayer.playbackLooper
            !looper.thread.isAlive
        }.getOrDefault(true)

        if (isDead) {
            AppLogger.w("[AME_ONLINE_PLAY]", ">>> ExoPlayer internal thread is dead or released. Recovering player instance...")
            isReleased = false
            if (!scope.isActive) {
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
                startBackgroundObservers()
            }
            runCatching { exoPlayer.release() }
            exoPlayer = createExoPlayer()
        }
    }

    private fun createExoPlayer(): ExoPlayer {
        // Audio-only renderer with Hi-Res safe AudioSink and decoder fallback
        // 注意：切勿开启 setEnableFloatOutput(true)。在 Media3 DefaultAudioSink 架构中，
        // 一旦开启浮点输出且输入为高解析度 PCM 时，DefaultAudioSink 会硬编码绕过并丢弃所有自定义 AudioProcessor（包括降采样与响度均衡），
        // 导致 >192kHz 音频无法进入 MaxSampleRateAudioProcessor 降采样，进而触发 AudioTrack.getMinBufferSize 越界抛出 IllegalStateException。
        val defaultAudioSink = androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
            .setAudioProcessors(arrayOf(
                MaxSampleRateAudioProcessor(192000),
                loudnessAudioProcessor,
                parametricEqAudioProcessor
            ))
            .setEnableFloatOutput(false)
            .setEnableAudioTrackPlaybackParams(false)
            .build()

        val isUsbExclusiveActive = isUsbBitPerfectActive()
        loudnessAudioProcessor.usbExclusiveBypass = isUsbExclusiveActive
        val finalAudioSink = com.decent.usbaudio.UsbAudioSink(
            delegate = defaultAudioSink,
            context = context,
            config = com.decent.usbaudio.UsbAudioSinkConfig(
                bitPerfectEnabled = isUsbExclusiveActive,
                forceRouteToSpeaker = true
            ),
            loudnessAudioProcessor = loudnessAudioProcessor
        ).also {
            it.setPreferHardwareVolume(EqPrefs.getPreferUsbHardwareVolume())
            usbAudioSink = it
        }

        val audioOnlyFactory = RenderersFactory { handler, _, audioListener, _, _ ->
            arrayOf(
                MediaCodecAudioRenderer(
                    context,
                    MediaCodecSelector.DEFAULT,
                    /* enableDecoderFallback = */ true,
                    handler,
                    audioListener,
                    finalAudioSink
                )
            )
        }

        // Data source: local NCM uses NcmDataSource, online uses HTTP + Cache
        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("AmePlayer/1.0")
            .setAllowCrossProtocolRedirects(true)

        val httpFactory = ResolvingDataSource.Factory(httpDataSourceFactory) { dataSpec ->
            val key = dataSpec.key
            val uriStr = dataSpec.uri.toString()
            AppLogger.d("[AME_ONLINE_PLAY]", ">>> [ExoPlayer ResolvingDataSource] Intercepting dataSpec key='$key', uri='$uriStr'")

            val media: PlayableMedia.Online? = (if (!key.isNullOrBlank()) mediaMap[key] as? PlayableMedia.Online else null)
                ?: mediaMap.values.filterIsInstance<PlayableMedia.Online>().find { online ->
                    uriStr.contains(online.id) || key?.contains(online.id) == true
                }

            if (media != null) {
                val cachedUrl = resolvedUrlCache[media.id]
                val cachedDetails = resolvedDetailsCache[media.id]
                val url = if (!cachedUrl.isNullOrBlank()) {
                    AppLogger.d("[AME_ONLINE_PLAY]", ">>> Using cached resolved URL for '${media.title}' (id=${media.id}): $cachedUrl")
                    if (_currentMedia.value?.id == media.id) {
                        if (cachedDetails != null) {
                            scope.launch(Dispatchers.Main) {
                                if (_currentMedia.value?.id == media.id) {
                                    applyAudioFormatFromResolvedDetails(cachedDetails)
                                    syncEffectiveDuration(exoPlayer, media)
                                }
                            }
                        }
                        if (ThemePrefs.volumeNormalizationEnabled && !isUsbBitPerfectActive()) {
                            val syncData = loudnessManager.getCachedLoudnessSync(
                                media = media,
                                qualityLevel = cachedDetails?.level.orEmpty(),
                                fileSignature = cachedDetails?.fileSignature.orEmpty()
                            )
                            if (syncData != null) {
                                loudnessAudioProcessor.resetForTrack(media.id, syncData)
                            }
                        }
                    }
                    cachedUrl
                } else {
                    AppLogger.i("[AME_ONLINE_PLAY]", ">>> Matched Online Track: id='${media.id}', title='${media.title}'")
                    val fetchedDetails = runBlocking { resolveOnlineSongDetails(media) }
                    if (fetchedDetails != null) {
                        val registered = loudnessManager.registerOnlineLoudness(
                            songId = media.id,
                            gainDb = fetchedDetails.gain,
                            peak = fetchedDetails.peak,
                            vdDb = fetchedDetails.vdDb,
                            isFreeTrial = fetchedDetails.isFreeTrial,
                            qualityLevel = fetchedDetails.level.orEmpty(),
                            fileSignature = fetchedDetails.fileSignature
                        )
                        if (_currentMedia.value?.id == media.id) {
                            if (registered != null &&
                                ThemePrefs.volumeNormalizationEnabled &&
                                !isUsbBitPerfectActive()
                            ) {
                                loudnessAudioProcessor.resetForTrack(media.id, registered)
                            }
                            scope.launch(Dispatchers.Main) {
                                if (_currentMedia.value?.id == media.id) {
                                    applyAudioFormatFromResolvedDetails(fetchedDetails)
                                    syncEffectiveDuration(exoPlayer, media)
                                    applyLoudnessNormalization(media)
                                }
                            }
                        }
                    }
                    fetchedDetails?.url
                }

                if (url != null) {
                    AppLogger.i("[AME_ONLINE_PLAY]", ">>> Injecting resolved URL into ExoPlayer DataSpec: $url")
                    dataSpec.withUri(url.toUri())
                } else {
                    AppLogger.e("[AME_ONLINE_PLAY]", ">>> CRITICAL: Failed to get URL for '${media.title}', throwing PlaybackException")
                    throw PlaybackException(
                        "Failed to resolve song URL for ${media.title}",
                        null,
                        PlaybackException.ERROR_CODE_REMOTE_ERROR
                    )
                }
            } else {
                AppLogger.w("[AME_ONLINE_PLAY]", ">>> WARNING: No PlayableMedia.Online match found in mediaMap for key='$key', uri='$uriStr'")
                dataSpec
            }
        }

        val cacheDataSourceFactory = CacheDataSource.Factory()
            .setCache(audioCache)
            .setUpstreamDataSourceFactory(httpFactory)
            .setCacheKeyFactory { dataSpec ->
                val rawKey = dataSpec.key ?: dataSpec.uri.toString()
                val media = mediaMap[rawKey] as? PlayableMedia.Online
                if (media != null) {
                    activeCacheKeyMap.computeIfAbsent(media.id) {
                        val levelKey = resolvedDetailsCache[media.id]?.level?.takeIf { it.isNotBlank() }
                            ?: sessionManager.getEffectiveQualityLevel().value
                        "${media.id}#$levelKey"
                    }
                } else {
                    rawKey
                }
            }
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        // Set contentResolver for NcmDataSource
        NcmDataSource.contentResolver = context.contentResolver

        // Routing DataSource: NCM → NcmDataSource (decrypted), content:// → ContentDataSource, http → Cache
        val contentDataSourceFactory = DataSource.Factory {
            androidx.media3.datasource.ContentDataSource(context)
        }

        val routingDataSourceFactory = DataSource.Factory {
            object : DataSource {
                private var delegate: DataSource? = null
                private var openedMediaId: String? = null
                private val transferListeners = mutableListOf<androidx.media3.datasource.TransferListener>()

                override fun addTransferListener(listener: androidx.media3.datasource.TransferListener) {
                    transferListeners.add(listener)
                    delegate?.addTransferListener(listener)
                }

                override fun open(dataSpec: androidx.media3.datasource.DataSpec): Long {
                    val key = dataSpec.key ?: ""
                    val scheme = dataSpec.uri.scheme ?: ""
                    openedMediaId = key.takeIf { it.isNotBlank() && !it.startsWith("ncm:") }
                    val target = when {
                        key.startsWith("ncm:") -> NcmDataSource()
                        scheme == "content" || scheme == "file" -> contentDataSourceFactory.createDataSource()
                        else -> cacheDataSourceFactory.createDataSource()
                    }
                    transferListeners.forEach { target.addTransferListener(it) }
                    delegate = target
                    return target.open(dataSpec)
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    return delegate!!.read(buffer, offset, length)
                }

                override fun getUri(): Uri = delegate?.uri ?: Uri.EMPTY

                override fun getResponseHeaders(): Map<String, List<String>> {
                    val headers = delegate?.responseHeaders.orEmpty()
                    val hasContentType = headers.keys.any { it.equals("Content-Type", ignoreCase = true) }
                    if (hasContentType) return headers
                    val mediaId = openedMediaId ?: return headers
                    val inferredMime = PlaybackSeekSupport.mimeTypeForFormat(resolvedDetailsCache[mediaId]?.formatType)
                        ?: return headers
                    return headers + ("Content-Type" to listOf(inferredMime))
                }

                override fun close() {
                    try {
                        delegate?.close()
                    } finally {
                        delegate = null
                        openedMediaId = null
                    }
                }
            }
        }

        val mediaSourceFactory = DefaultMediaSourceFactory(context, PlaybackSeekSupport.createExtractorsFactory())
            .setDataSourceFactory(routingDataSourceFactory)

        // Larger max buffer for high-bitrate FLAC (96kHz stereo ≈ 3Mbps), with fast startup thresholds
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                15_000,  // minBufferMs
                50_000,  // maxBufferMs
                1_800,   // bufferForPlaybackMs (fast track start & seek)
                3_500    // bufferForPlaybackAfterRebufferMs
            )
            .build()

        val player = ExoPlayer.Builder(context, audioOnlyFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(defaultMusicAudioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            // 默认仅持本地播放锁（WAKE_MODE_LOCAL），避免播放本地无损文件时长期占用 Wi-Fi 高性能锁；
            // 播放在线曲目时由 updateWakeModeForMedia 动态切至 WAKE_MODE_NETWORK。
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        // Dynamic audio offload: enabled for standard <=48kHz playback when software DSP & USB exclusive are inactive;
        // disabled for Hi-Res (>48kHz), USB exclusive, or active loudness DSP to preserve stability & audio fidelity.
        val initialOffloadMode = if (!ThemePrefs.volumeNormalizationEnabled && !_eqState.value.isActive && !isUsbBitPerfectActive()) {
            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
        } else {
            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
        }
        val offloadPrefs = TrackSelectionParameters.AudioOffloadPreferences.Builder()
            .setAudioOffloadMode(initialOffloadMode)
            .build()
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setAudioOffloadPreferences(offloadPrefs)
            .build()

        player.repeatMode = when (_repeatMode.value) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }
        player.shuffleModeEnabled = _shuffleEnabled.value
        player.volume = _volume.value
        // 必须保持 false：让 ExoPlayer 在当前曲目自然播完时无缝自动推进到下一首，避免曲间音频输出中断
        player.pauseAtEndOfMediaItems = false

        // Player listener
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                val effectivePlaying = if (isFadingOut) false else isPlaying
                _isPlaying.value = effectivePlaying
                playHistoryReporter.onPlayingChanged(effectivePlaying && !isInterTrackWaiting)
                AppLogger.i("[AME_ONLINE_PLAY]", ">>> ExoPlayer onIsPlayingChanged: $isPlaying (isFadingOut=$isFadingOut)")
                if (effectivePlaying) {
                    ensurePlaybackServiceStarted(requireForeground = true)
                    usbAudioManager.refreshActiveOutputDevice()
                }
                syncIslandState()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                val reasonName = when (reason) {
                    Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "USER_REQUEST"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "AUDIO_FOCUS_LOSS"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "AUDIO_BECOMING_NOISY"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "REMOTE"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "END_OF_MEDIA_ITEM"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG -> "SUPPRESSED_TOO_LONG"
                    else -> "UNKNOWN($reason)"
                }
                AppLogger.i("[AME_ONLINE_PLAY]", ">>> ExoPlayer onPlayWhenReadyChanged: playWhenReady=$playWhenReady, reason=$reasonName")
            }

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                if (playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                    AppLogger.w("[AME_ONLINE_PLAY]", ">>> ExoPlayer onPlaybackSuppressionReasonChanged: $playbackSuppressionReason")
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val stateName = when (playbackState) {
                    Player.STATE_IDLE -> "IDLE"
                    Player.STATE_BUFFERING -> "BUFFERING"
                    Player.STATE_READY -> "READY"
                    Player.STATE_ENDED -> "ENDED"
                    else -> "UNKNOWN"
                }
                AppLogger.i("[AME_ONLINE_PLAY]", ">>> ExoPlayer onPlaybackStateChanged: $stateName ($playbackState)")
                _playbackState.value = when (playbackState) {
                    Player.STATE_IDLE -> PlaybackState.IDLE
                    Player.STATE_BUFFERING -> PlaybackState.BUFFERING
                    Player.STATE_READY -> PlaybackState.READY
                    Player.STATE_ENDED -> PlaybackState.ENDED
                    else -> PlaybackState.IDLE
                }
                if (playbackState == Player.STATE_READY) {
                    val currentMedia = _currentMedia.value
                    if (currentMedia is PlayableMedia.Online) {
                        val details = resolvedDetailsCache[currentMedia.id]
                        if (details == null) {
                            updateAudioFormatFromExo(player.audioFormat)
                        }
                    } else {
                        updateAudioFormatFromExo(player.audioFormat)
                    }
                    val realDuration = syncEffectiveDuration(player, currentMedia)
                    if (realDuration > 0L) {
                        playHistoryReporter.onDurationKnown(currentMedia, realDuration)
                        val currentItem = player.currentMediaItem
                        val existingDuration = currentItem?.mediaMetadata?.durationMs ?: 0L
                        if (currentItem != null && existingDuration <= 0L) {
                            val updatedMeta = currentItem.mediaMetadata.buildUpon()
                                .setDurationMs(realDuration)
                                .build()
                            MediaMetadataHelper.updateCurrentPlayingMetadata(
                                player = player,
                                mediaId = currentItem.mediaId,
                                updatedMetadata = updatedMeta
                            )
                        }
                    } else if (currentMedia != null) {
                        probeFallbackDurationAsync(currentMedia)
                    }
                }
                if (playbackState == Player.STATE_ENDED) {
                    playHistoryReporter.onPlaybackEnded()
                }
                if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
                    updateWakeModeForMedia(null)
                    islandManager.cancelIsland()
                }
                if (playbackState == Player.STATE_ENDED && _infinitePlayMode.value.isActive) {
                    checkAndPrefetchInfiniteQueue(autoAdvanceWhenAppended = true)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val id = mediaItem?.mediaId
                AppLogger.i("[AME_ONLINE_PLAY]", ">>> ExoPlayer onMediaItemTransition: mediaId='$id', reason=$reason")
                val currentMedia = id?.let { mediaMap[it] }
                _currentMedia.value = sanitizeMediaForSource(currentMedia, effectiveSourceTypeFor(currentMedia))
                _currentIndex.value = player.currentMediaItemIndex
                _currentPositionMs.value = player.currentPosition.coerceAtLeast(0L)
                val transitionDuration = syncEffectiveDuration(player, currentMedia)

                // 优先同步预置音频处理器增益（利用预加载的下一曲响度，零延迟且无需暂停打断音频输出）
                prepareLoudnessSync(currentMedia)

                if (currentMedia != null) {
                    saveLastPlaybackState(savePlaylistItems = false)
                    listenTogetherManager.onLocalPlaybackAction(
                        commandType = "GOTO",
                        positionMs = player.currentPosition.coerceAtLeast(0L)
                    )
                }

                if (currentMedia is PlayableMedia.Online) {
                    val details = resolvedDetailsCache[currentMedia.id]
                    if (details != null) {
                        applyAudioFormatFromResolvedDetails(details)
                    } else {
                        updateAudioFormatFromExo(player.audioFormat)
                    }
                } else {
                    updateAudioFormatFromExo(player.audioFormat)
                }

                // 自然切歌（上一首播完自动进入下一首 / 单曲循环重复）保持无缝连续输出：
                // 不再强制调用 player.pause() 与 1s 等候 / 淡入静音，避免切歌后音频短暂暂停而播放状态继续推进
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
                ) {
                    interTrackWaitJob?.cancel()
                    interTrackWaitJob = null
                    if (isInterTrackWaiting) {
                        isInterTrackWaiting = false
                        _loudnessState.value = _loudnessState.value.copy(isInterTrackWaiting = false)
                    }
                    if (!isFadingOut && fadeJob?.isActive != true && currentFadeMultiplier < 1.0f) {
                        applyEffectiveVolume(1.0f)
                    }
                    AppLogger.i(
                        "[AME_ONLINE_PLAY]",
                        ">>> Seamless auto-transition to '${currentMedia?.title ?: id}' (reason=$reason), keeping continuous audio output"
                    )
                }

                val realDur = transitionDuration.takeIf { it > 0L } ?: (currentMedia?.durationMs ?: 0L)
                val scrobbleSourceType = effectiveSourceTypeFor(currentMedia)
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
                ) {
                    playHistoryReporter.onTrackAutoTransition(
                        nextMedia = currentMedia,
                        isPlaying = player.isPlaying,
                        nextDurationMs = realDur,
                        sourceType = scrobbleSourceType
                    )
                } else {
                    playHistoryReporter.onTrackChanged(
                        media = currentMedia,
                        isPlaying = player.isPlaying && !isInterTrackWaiting,
                        durationMs = realDur,
                        sourceType = scrobbleSourceType
                    )
                }
                onTrackChanged(currentMedia)
                applyLoudnessNormalization(currentMedia)
                prefetchUpcomingTracksLoudness()
                syncIslandState()
                if (_infinitePlayMode.value.isActive) {
                    checkAndPrefetchInfiniteQueue(autoAdvanceWhenAppended = false)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE &&
                    lastUserSeekRealtimeMs > 0L &&
                    SystemClock.elapsedRealtime() - lastUserSeekRealtimeMs <= 5_000L
                ) {
                    lastUserSeekRealtimeMs = 0L
                    AppLogger.w("[AME_ONLINE_PLAY]", ">>> Seek target exceeded unknown-length stream EOF; recovering playback gracefully")
                    when {
                        player.repeatMode == Player.REPEAT_MODE_ONE -> {
                            player.seekTo(0L)
                            player.prepare()
                            player.play()
                        }
                        player.hasNextMediaItem() -> {
                            player.seekToNextMediaItem()
                            player.prepare()
                            player.play()
                        }
                        else -> {
                            player.seekTo(0L)
                            player.prepare()
                            player.pause()
                        }
                    }
                    return
                }
                AppLogger.e("[AME_ONLINE_PLAY]", ">>> ExoPlayer Playback ERROR: errorCode=${error.errorCode}, message=${error.message}, cause=${error.cause}", error)
                val errorMessage = error.message ?: "播放遇到了错误 (${error.errorCode})"
                _error.value = errorMessage
                _isPlaying.value = false
                _playbackState.value = PlaybackState.IDLE
                islandManager.cancelIsland()
                player.currentMediaItem?.mediaId?.let {
                    resolvedUrlCache.remove(it)
                    resolvedDetailsCache.remove(it)
                    activeCacheKeyMap.remove(it)
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                if (_infinitePlayMode.value.isActive) {
                    if (repeatMode != Player.REPEAT_MODE_OFF) {
                        player.repeatMode = Player.REPEAT_MODE_OFF
                    }
                    _repeatMode.value = RepeatMode.OFF
                    return
                }
                val mode = when (repeatMode) {
                    Player.REPEAT_MODE_OFF -> RepeatMode.OFF
                    Player.REPEAT_MODE_ALL -> RepeatMode.ALL
                    Player.REPEAT_MODE_ONE -> RepeatMode.ONE
                    else -> RepeatMode.OFF
                }
                fixedRepeatMode = mode
                _repeatMode.value = mode
                ThemePrefs.playbackRepeatMode = mode.name
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                refreshShuffledOrderIndices(timeline)
                syncEffectiveDuration(player, _currentMedia.value)
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                if (_infinitePlayMode.value.isActive) {
                    if (shuffleModeEnabled) {
                        player.shuffleModeEnabled = false
                    }
                    _shuffleEnabled.value = false
                    refreshShuffledOrderIndices(player.currentTimeline)
                    return
                }
                fixedShuffleEnabled = shuffleModeEnabled
                _shuffleEnabled.value = shuffleModeEnabled
                ThemePrefs.playbackShuffleEnabled = shuffleModeEnabled
                refreshShuffledOrderIndices(player.currentTimeline)
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                val currentMedia = _currentMedia.value
                if (currentMedia is PlayableMedia.Online) {
                    val details = resolvedDetailsCache[currentMedia.id]
                    if (details != null) {
                        applyAudioFormatFromResolvedDetails(details)
                    } else {
                        updateAudioFormatFromExo(player.audioFormat)
                    }
                } else {
                    updateAudioFormatFromExo(player.audioFormat)
                }
            }
        })

        val currentDevice = usbAudioManager.connectedUsbDevice.value
        val isExclusiveActive = usbAudioManager.isExclusiveModeEnabled.value &&
            currentDevice != null &&
            (usbAudioManager.usbDeviceDetails.value?.hasPermission == true)
        finalAudioSink.setExclusiveVolume(
            computeExclusiveEffectiveVolume(
                systemVolRatio = systemVolumeRatio,
                appVol = _volume.value.coerceIn(0f, 1f),
                usbPreLinearGain = computeUsbPreAttenuationLinearGain(),
                fadeMultiplier = 1f
            )
        )
        if (isExclusiveActive) {
            player.setPreferredAudioDevice(null)
        } else if (currentDevice != null) {
            player.setPreferredAudioDevice(currentDevice)
        }

        finalAudioSink.attachToPlayer(player)

        return player
    }

    private fun startBackgroundObservers() {
        scope.launch {
            kotlinx.coroutines.flow.combine(
                ThemePrefs.usbPreAttenuationEnabledFlow,
                ThemePrefs.usbAttenuationMatchModeFlow,
                ThemePrefs.usbDefaultAttenuationDbFlow,
                ThemePrefs.usbDeviceAttenuationMapFlow
            ) { _, _, _, _ -> Unit }.collect {
                applyEffectiveVolume()
            }
        }
        scope.launch {
            ThemePrefs.neteaseScrobbleEnabledFlow.collect { enabled ->
                playHistoryReporter.setEnabled(enabled)
                if (enabled) {
                    val media = _currentMedia.value
                    if (media != null) {
                        playHistoryReporter.onTrackChanged(
                            media = media,
                            isPlaying = _isPlaying.value && !isInterTrackWaiting,
                            durationMs = _durationMs.value,
                            sourceType = effectiveSourceTypeFor(media)
                        )
                    }
                }
            }
        }
        // Position ticker & in-app lyric sync & live island refresh
        // 使用 collectLatest 监听 _isPlaying：暂停时彻底挂起零唤醒；播放时按 100ms 节拍同步，
        // 不再在轮询循环内高频重复解析音频格式，降低主线程与 CPU 唤醒功耗。
        scope.launch {
            _isPlaying.collectLatest { playing ->
                if (!playing) return@collectLatest
                var islandTickCounter = 0
                val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                while (isActive) {
                    val isInteractive = powerManager?.isInteractive != false
                    val pos = exoPlayer.currentPosition
                    _currentPositionMs.value = pos
                    val currentMedia = _currentMedia.value
                    syncEffectiveDuration(exoPlayer, currentMedia)
                    val needLyricTick = isInteractive || isLiveIslandEnabled || (isInteractive && isFloatingLyricActive)
                    val lyricChanged = if (needLyricTick) updateCurrentLyricForPosition(pos) else false
                    islandTickCounter++
                    if (isInteractive &&
                        islandTickCounter % 3 == 0 &&
                        ThemePrefs.volumeNormalizationEnabled &&
                        !isUsbBitPerfectActive() &&
                        loudnessAudioProcessor.isRealtimeAgcRunning &&
                        currentMedia != null &&
                        loudnessAudioProcessor.currentMediaId == currentMedia.id
                    ) {
                        val liveDb = loudnessAudioProcessor.currentGainDbLive
                        val curState = _loudnessState.value
                        if (kotlin.math.abs(curState.appliedGainDb - liveDb) >= 0.1f) {
                            _loudnessState.value = curState.copy(
                                appliedGainDb = liveDb,
                                linearMultiplier = loudnessAudioProcessor.currentMultiplier,
                                source = if (curState.source == LoudnessSource.DEFAULT_FALLBACK) {
                                    LoudnessSource.REALTIME_AGC
                                } else {
                                    curState.source
                                }
                            )
                        }
                    }
                    if (isLiveIslandEnabled && (lyricChanged || islandTickCounter >= 10)) {
                        islandTickCounter = 0
                        syncIslandState()
                    }
                    // 熄屏且未启用实况通知时降频至 1.5s，减少后台主线程高频唤醒
                    delay(if (isInteractive || isLiveIslandEnabled) 100.milliseconds else 1500.milliseconds)
                }
            }
        }

        // Observe Live Island switch changes from ThemePrefs
        scope.launch {
            ThemePrefs.liveIslandEnabledFlow.collect {
                syncIslandState()
            }
        }

        // Observe playback fade enabled switch changes
        scope.launch {
            ThemePrefs.playbackFadeEnabledFlow.collect { enabled ->
                if (!enabled && fadeJob?.isActive == true) {
                    val wasFadingOut = isFadingOut
                    fadeJob?.cancel()
                    isFadingOut = false
                    if (wasFadingOut) {
                        _isPlaying.value = false
                        exoPlayer.pause()
                    }
                    applyEffectiveVolume(1.0f)
                }
            }
        }

        // USB Exclusive mode, device, and permission observer
        scope.launch {
            kotlinx.coroutines.flow.combine(
                usbAudioManager.isExclusiveModeEnabled,
                usbAudioManager.connectedUsbDevice,
                usbAudioManager.usbDeviceDetails
            ) { isExclusive, device, details ->
                Triple(isExclusive, device, details?.hasPermission == true)
            }.collect { (isExclusive, device, hasPermission) ->
                applyUsbAudioRouting(device, isExclusive, hasPermission)
                updateEqOutputRouteStatus()
            }
        }

        // General audio output device observer (Bluetooth, wired, USB, speaker, etc.) for AutoEQ switching
        scope.launch {
            usbAudioManager.activeOutputDevice.collect { device ->
                handleAudioOutputDeviceChangedForEq(device)
            }
        }

        // Observe Quality / Network Isolation / Special Fallback preference changes to clear URL cache dynamically
        scope.launch {
            kotlinx.coroutines.flow.combine(
                sessionManager.qualityState,
                sessionManager.networkQualityIsolationState,
                sessionManager.wifiQualityState,
                sessionManager.cellularQualityState,
                sessionManager.specialQualityFallbackState
            ) { unified, isolated, wifi, cellular, specialFallback ->
                listOf(unified.value, isolated.toString(), wifi.value, cellular.value, specialFallback.value)
            }.drop(1).collect { snapshot ->
                AppLogger.i("[AME_ONLINE_PLAY]", ">>> Quality preference changed ($snapshot), clearing resolved URL cache.")
                resolvedUrlCache.clear()
                resolvedDetailsCache.clear()
            }
        }

        // Observe Wi-Fi / cellular transport switches so isolated playback quality takes effect for subsequent fetches
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                lastNetworkWasWifi = sessionManager.isWifiConnected()
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        playHistoryReporter.onNetworkAvailable()
                    }

                    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                        if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                            playHistoryReporter.onNetworkAvailable()
                        }
                        val nowWifi = networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                            networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                        if (lastNetworkWasWifi != null && lastNetworkWasWifi != nowWifi && sessionManager.isNetworkQualityIsolationEnabled()) {
                            AppLogger.i("[AME_ONLINE_PLAY]", ">>> Network transport switched (isWifi=$nowWifi) with quality isolation enabled, clearing URL cache.")
                            resolvedUrlCache.clear()
                            resolvedDetailsCache.clear()
                        }
                        lastNetworkWasWifi = nowWifi
                    }

                    override fun onLost(network: Network) {
                        val nowWifi = sessionManager.isWifiConnected()
                        if (lastNetworkWasWifi != null && lastNetworkWasWifi != nowWifi && sessionManager.isNetworkQualityIsolationEnabled()) {
                            resolvedUrlCache.clear()
                            resolvedDetailsCache.clear()
                        }
                        lastNetworkWasWifi = nowWifi
                    }
                }
                cm.registerDefaultNetworkCallback(cb)
                networkCallback = cb
            }
        }

        // Observe Volume Normalization preference changes (including Negative Gain Only & Loudness Offset)
        scope.launch {
            val offsetFlow = kotlinx.coroutines.flow.combine(
                ThemePrefs.loudnessOffsetModeFlow,
                ThemePrefs.loudnessOffsetPercentFlow,
                ThemePrefs.loudnessOffsetTenthsDbFlow
            ) { mode, percent, tenthsDb ->
                Triple(mode, percent, tenthsDb)
            }
            kotlinx.coroutines.flow.combine(
                ThemePrefs.volumeNormalizationFlow,
                ThemePrefs.targetLoudnessFlow,
                ThemePrefs.loudnessPeakLimitFlow,
                ThemePrefs.loudnessNegativeGainOnlyFlow,
                offsetFlow
            ) { enabled, targetLufs, peakLimit, negativeOnly, offset ->
                listOf(enabled, targetLufs, peakLimit, negativeOnly, offset)
            }.collect {
                applyLoudnessNormalization()
            }
        }

        // Observe loudness prefetch count / normalization toggle so changes take effect immediately
        scope.launch {
            kotlinx.coroutines.flow.combine(
                ThemePrefs.volumeNormalizationFlow,
                ThemePrefs.loudnessPrefetchCountFlow
            ) { enabled, count ->
                enabled to count
            }.drop(1).collect {
                prefetchUpcomingTracksLoudness()
            }
        }

        loudnessAudioProcessor.onPreviewLoudnessMeasured = { mediaId, previewData ->
            val details = resolvedDetailsCache[mediaId]
            val platform = if (mediaMap[mediaId] is PlayableMedia.LocalNcm) {
                LoudnessManager.PLATFORM_LOCAL
            } else {
                LoudnessManager.PLATFORM_NETEASE
            }
            loudnessManager.saveLoudness(
                mediaId = mediaId,
                data = previewData,
                sourcePlatform = platform,
                qualityLevel = details?.level.orEmpty(),
                fileSignature = details?.fileSignature.orEmpty()
            )
            val cur = _currentMedia.value
            if (cur?.id == mediaId &&
                ThemePrefs.volumeNormalizationEnabled &&
                !isUsbBitPerfectActive() &&
                !loudnessAudioProcessor.isFinalLocked
            ) {
                val existingState = _loudnessState.value
                val sameTrack = existingState.currentMediaTitle == cur.title
                if (!sameTrack || previewData.source.priority >= existingState.source.priority) {
                    val target = ThemePrefs.effectiveTargetLoudnessLufs
                    val negOnly = ThemePrefs.loudnessNegativeGainOnly
                    val gain = EbuR128Calculator.computeGain(
                        loudness = previewData,
                        targetLufs = target,
                        peakLimitEnabled = ThemePrefs.loudnessPeakLimitEnabled,
                        negativeGainOnly = negOnly
                    )
                    _loudnessState.value = LoudnessNormalizationState(
                        isEnabled = true,
                        targetLufs = target,
                        currentMediaTitle = cur.title,
                        sourceLoudnessLufs = previewData.integratedLufs,
                        sourcePeakDb = previewData.peakDb,
                        appliedGainDb = gain.effectiveGainDb,
                        linearMultiplier = gain.linearMultiplier,
                        isPeakLimited = gain.isPeakLimited,
                        isNegativeGainOnly = negOnly,
                        isBypassedForUsbExclusive = false,
                        source = previewData.source,
                        upcomingAverageLufs = upcomingAverageLufs,
                        prefetchedCount = upcomingPrefetchedCount,
                        prefetchedTotalCount = upcomingPrefetchedTotalCount,
                        isInterTrackWaiting = isInterTrackWaiting
                    )
                }
            }
        }

        loudnessAudioProcessor.onLoudnessMeasured = { mediaId, data ->
            val details = resolvedDetailsCache[mediaId]
            val platform = if (mediaMap[mediaId] is PlayableMedia.LocalNcm) {
                LoudnessManager.PLATFORM_LOCAL
            } else {
                LoudnessManager.PLATFORM_NETEASE
            }
            loudnessManager.saveLoudness(
                mediaId = mediaId,
                data = data,
                sourcePlatform = platform,
                qualityLevel = details?.level.orEmpty(),
                fileSignature = details?.fileSignature.orEmpty()
            )
            val cur = _currentMedia.value
            if (cur?.id == mediaId && !isUsbBitPerfectActive()) {
                val target = ThemePrefs.effectiveTargetLoudnessLufs
                val negOnly = ThemePrefs.loudnessNegativeGainOnly
                val gain = EbuR128Calculator.computeGain(
                    loudness = data,
                    targetLufs = target,
                    peakLimitEnabled = ThemePrefs.loudnessPeakLimitEnabled,
                    negativeGainOnly = negOnly
                )
                loudnessAudioProcessor.setStaticGain(
                    gain.effectiveGainDb,
                    gain.linearMultiplier,
                    isFinal = true,
                    smoothSec = 0.6,
                    source = data.source
                )
                _loudnessState.value = LoudnessNormalizationState(
                    isEnabled = ThemePrefs.volumeNormalizationEnabled,
                    targetLufs = target,
                    currentMediaTitle = cur.title,
                    sourceLoudnessLufs = data.integratedLufs,
                    sourcePeakDb = data.peakDb,
                    appliedGainDb = gain.effectiveGainDb,
                    linearMultiplier = gain.linearMultiplier,
                    isPeakLimited = gain.isPeakLimited,
                    isNegativeGainOnly = negOnly,
                    isBypassedForUsbExclusive = false,
                    source = data.source,
                    upcomingAverageLufs = upcomingAverageLufs,
                    prefetchedCount = upcomingPrefetchedCount,
                    prefetchedTotalCount = upcomingPrefetchedTotalCount,
                    isInterTrackWaiting = isInterTrackWaiting
                )
            }
        }

        // Register system volume listener to keep player volume and USB DAC volume in sync
        try {
            val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(volumeReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(volumeReceiver, filter)
            }
        } catch (e: Exception) {
            AppLogger.d("[AME_VOLUME]", "Volume broadcast registration skipped: ${e.message}")
        }
        try {
            context.contentResolver.registerContentObserver(
                Settings.System.CONTENT_URI,
                true,
                volumeObserver
            )
        } catch (e: Exception) {
            AppLogger.d("[AME_VOLUME]", "Volume content observer registration skipped: ${e.message}")
        }
        syncVolumeFromSystem()
    }

    private var scanJob: Job? = null

    @Volatile
    private var activeTier2ScanMediaId: String? = null

    private fun effectiveSourceTypeFor(media: PlayableMedia?): PlaylistSourceType {
        return when (val current = _playlistSourceType.value) {
            PlaylistSourceType.ONLINE -> PlaylistSourceType.ONLINE
            PlaylistSourceType.LOCAL -> PlaylistSourceType.LOCAL
            PlaylistSourceType.NONE -> if (media is PlayableMedia.Online) PlaylistSourceType.ONLINE else PlaylistSourceType.LOCAL
        }
    }

    private fun resolveLocalFileSignature(media: PlayableMedia.LocalNcm): String {
        val bytes = runCatching {
            val uri = Uri.parse(media.uri)
            if (uri.scheme == "content") {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
            } else {
                File(uri.path ?: media.uri).length()
            }
        }.getOrDefault(0L)
        return if (bytes > 0L) "size:$bytes" else ""
    }

    /**
     * 统一下载/解析在线曲目 URL 详情并自动去重并发请求
     */
    private suspend fun resolveOnlineSongDetails(media: PlayableMedia.Online): Akari.NCM.player.api.ResolvedSongUrl? {
        resolvedDetailsCache[media.id]?.let { cached ->
            if (resolvedUrlCache[media.id] == cached.url) return cached
        }
        val existingDeferred = inflightUrlFetches[media.id]
        if (existingDeferred != null && existingDeferred.isActive) {
            return existingDeferred.await()
        }
        val deferred = scope.async(Dispatchers.IO) {
            try {
                val targetQuality = sessionManager.getEffectiveQualityLevel()
                var details = ncmApi.getSongUrlDetails(media, quality = targetQuality)
                if (details == null && media.isCloudDrive) {
                    val original = Akari.NCM.player.api.NcmCloudDriveApi.getCloudOriginalFile(
                        ncmApi = ncmApi,
                        playSongId = media.id.toLongOrNull() ?: 0L,
                        cloudFileId = media.cloudFileId
                    ).getOrNull()
                    if (original != null) {
                        details = Akari.NCM.player.api.ResolvedSongUrl(
                            url = original.url,
                            formatType = original.extension,
                            level = if (original.extension == "flac" || original.extension == "wav") "lossless" else "exhigh",
                            size = original.fileSizeBytes.takeIf { it > 0L }
                        )
                    }
                }
                if (details != null) {
                    resolvedUrlCache[media.id] = details.url
                    resolvedDetailsCache[media.id] = details
                    loudnessManager.registerOnlineLoudness(
                        songId = media.id,
                        gainDb = details.gain,
                        peak = details.peak,
                        vdDb = details.vdDb,
                        isFreeTrial = details.isFreeTrial,
                        qualityLevel = details.level.orEmpty(),
                        fileSignature = details.fileSignature
                    )
                }
                details
            } finally {
                inflightUrlFetches.remove(media.id)
            }
        }
        inflightUrlFetches[media.id] = deferred
        return deferred.await()
    }

    /**
     * 切歌瞬间同步预置音频处理器的初始增益（P0 零延迟，避免首帧 PCM 漏出未均衡音频）
     */
    private fun prepareLoudnessSync(media: PlayableMedia?) {
        val usbBypass = isUsbBitPerfectActive()
        val negOnly = ThemePrefs.loudnessNegativeGainOnly
        if (media == null || !ThemePrefs.volumeNormalizationEnabled || usbBypass) {
            loudnessAudioProcessor.updateSettings(
                enabled = ThemePrefs.volumeNormalizationEnabled,
                target = ThemePrefs.effectiveTargetLoudnessLufs,
                peakLimit = ThemePrefs.loudnessPeakLimitEnabled,
                negativeGainOnly = negOnly,
                usbExclusiveBypass = usbBypass
            )
            loudnessAudioProcessor.resetForTrack(media?.id, null)
            stageNextTrackLoudness()
            return
        }

        // 若音频处理器已通过 onStreamDiscontinuity 提前无缝切入该曲目并生效了静态增益，
        // 则保留当前运行的平滑增益状态，跳过重复重置，避免打断无缝播放
        if (loudnessAudioProcessor.currentMediaId == media.id && loudnessAudioProcessor.staticGainDb != null) {
            AppLogger.d(
                "[AME_LOUDNESS]",
                "Track '${media.id}' loudness already applied seamlessly (${loudnessAudioProcessor.staticGainDb} dB), keeping continuous output"
            )
            stageNextTrackLoudness()
            return
        }

        loudnessAudioProcessor.updateSettings(
            enabled = true,
            target = ThemePrefs.effectiveTargetLoudnessLufs,
            peakLimit = ThemePrefs.loudnessPeakLimitEnabled,
            negativeGainOnly = negOnly,
            usbExclusiveBypass = false
        )
        val details = resolvedDetailsCache[media.id]
        val sourceType = effectiveSourceTypeFor(media)
        val qLevel = if (media is PlayableMedia.LocalNcm) "local" else details?.level.orEmpty()
        val fileSig = if (media is PlayableMedia.LocalNcm) resolveLocalFileSignature(media) else details?.fileSignature.orEmpty()
        val cached = loudnessManager.getCachedLoudnessSync(
            media = media,
            qualityLevel = qLevel,
            fileSignature = fileSig,
            sourceType = sourceType
        )
        if (cached != null) {
            loudnessAudioProcessor.applyTrackTransition(media.id, cached, isSeamless = true)
            stageNextTrackLoudness()
            return
        }
        val avg = upcomingAverageLufs
        if (avg != null) {
            val prior = LoudnessData(avg, 1.0f, LoudnessSource.QUEUE_AVERAGE)
            loudnessAudioProcessor.applyTrackTransition(media.id, prior, isSeamless = true)
        } else {
            loudnessAudioProcessor.applyTrackTransition(media.id, null, isSeamless = true)
        }
        stageNextTrackLoudness()
    }

    /**
     * 将下一首待播曲目的响度预置到音频处理器中，以便在流不连续点（Stream Discontinuity）
     * 出现时，直接在首帧解码 PCM 进入管线前无缝生效新曲目增益，彻底消除切歌半秒后的音量骤降。
     */
    private fun stageNextTrackLoudness() {
        if (isReleased) return
        if (!ThemePrefs.volumeNormalizationEnabled || isUsbBitPerfectActive()) {
            loudnessAudioProcessor.stageNextTrack(null, null)
            return
        }
        val nextTrack = getUpcomingTracks(1).firstOrNull()
        if (nextTrack == null) {
            loudnessAudioProcessor.stageNextTrack(null, null)
            return
        }
        val cachedDetails = resolvedDetailsCache[nextTrack.id]
        val trackSourceType = effectiveSourceTypeFor(nextTrack)
        val qLevel = if (nextTrack is PlayableMedia.LocalNcm) "local" else cachedDetails?.level.orEmpty()
        val fileSig = if (nextTrack is PlayableMedia.LocalNcm) resolveLocalFileSignature(nextTrack) else cachedDetails?.fileSignature.orEmpty()
        val cached = loudnessManager.getCachedLoudnessSync(
            media = nextTrack,
            qualityLevel = qLevel,
            fileSignature = fileSig,
            sourceType = trackSourceType
        )
        val stagedLoudness = cached ?: upcomingAverageLufs?.let { avg ->
            LoudnessData(avg, 1.0f, LoudnessSource.QUEUE_AVERAGE)
        }
        loudnessAudioProcessor.stageNextTrack(nextTrack.id, stagedLoudness)
    }

    /**
     * Tier 2 异步 11×3s 等距稀疏探测（HTTP Range 并发拉取 + 容器索引寻址）：
     * - 延迟 ~350ms 避让首帧缓冲带宽竞争，确保起播丝滑；
     * - 优先并发拉取 20%/40%/60%/80% 中段切片快速给出可靠初判；
     * - 全 11 段完成后合并做 400ms/75% 双重门控 + P75 锚点 + 4x 真峰值锁定，
     *   写入 P0 SQLite 缓存，并通过 1.2s 对数斜坡无缝交接至静态模式；
     * - 若服务端不支持 HTTP Range 或失败，无缝交由 Tier 3 Look-ahead 非对称 AGC + Freeze Gate 兜底。
     */
    private fun scanTrackLoudnessTier2(media: PlayableMedia, deferForFirstFrame: Boolean) {
        if (scanJob?.isActive == true && activeTier2ScanMediaId == media.id) {
            return
        }
        scanJob?.cancel()
        activeTier2ScanMediaId = media.id
        scanJob = scope.launch(Dispatchers.IO) {
            try {
            val platform: String
            var qualityLevel = ""
            var fileSignature = ""
            val dataSource: String? = when (media) {
                is PlayableMedia.LocalNcm -> {
                    platform = LoudnessManager.PLATFORM_LOCAL
                    qualityLevel = "local"
                    fileSignature = resolveLocalFileSignature(media)
                    media.uri
                }
                is PlayableMedia.Online -> {
                    platform = LoudnessManager.PLATFORM_NETEASE
                    val details = resolvedDetailsCache[media.id] ?: resolveOnlineSongDetails(media)
                    if (details != null) {
                        qualityLevel = details.level.orEmpty()
                        fileSignature = details.fileSignature
                        val registered = loudnessManager.registerOnlineLoudness(
                            songId = media.id,
                            gainDb = details.gain,
                            peak = details.peak,
                            vdDb = details.vdDb,
                            isFreeTrial = details.isFreeTrial,
                            qualityLevel = qualityLevel,
                            fileSignature = fileSignature
                        )
                        if (registered != null) {
                            withContext(Dispatchers.Main) {
                                if (_currentMedia.value?.id == media.id &&
                                    ThemePrefs.volumeNormalizationEnabled
                                ) {
                                    applyLoudnessNormalization(media)
                                }
                            }
                            return@launch
                        }
                        details.url
                    } else {
                        resolvedUrlCache[media.id]
                    }
                }
            }

            val alreadyLocked = !isUsbBitPerfectActive() && loudnessAudioProcessor.isFinalLocked
            if (dataSource.isNullOrBlank() || !isActive || alreadyLocked) return@launch

            // 在线首帧缓冲优先策略（改善计划 §4.1）：优先保证播放缓冲区前 5 秒下载完成，
            // 再以 3–4 并发 HTTP Range 请求拉取其余稀疏切片，避免阻塞首帧起播（最长等待 2.5s 防卡死）。
            if (deferForFirstFrame && media is PlayableMedia.Online) {
                val waitStart = SystemClock.elapsedRealtime()
                while (isActive && SystemClock.elapsedRealtime() - waitStart < 2_500L) {
                    val hasInitialBuffer = withContext(Dispatchers.Main) {
                        if (_currentMedia.value?.id != media.id) return@withContext true
                        val bufferedAhead = (exoPlayer.bufferedPosition - exoPlayer.currentPosition).coerceAtLeast(0L)
                        val dur = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                        val targetAhead = if (dur in 1L..5_000L) (dur * 8 / 10).coerceAtLeast(1_000L) else 5_000L
                        bufferedAhead >= targetAhead || exoPlayer.playbackState == Player.STATE_ENDED
                    }
                    if (hasInitialBuffer) break
                    delay(120L)
                }
            }
            if (!isActive || (!isUsbBitPerfectActive() && loudnessAudioProcessor.isFinalLocked)) return@launch

            val sparseAnalysis = Akari.NCM.player.core.loudness.TrackLoudnessScanner.scanTrackSparse11x3s(
                context = context,
                dataSource = dataSource,
                onMidSegmentsReady = { midPreview ->
                    val bypassNow = isUsbBitPerfectActive()
                    val allowUpdate = if (bypassNow) {
                        true
                    } else {
                        !loudnessAudioProcessor.isFinalLocked &&
                            midPreview.source.priority >= loudnessAudioProcessor.currentSource.priority
                    }
                    if (allowUpdate) {
                        loudnessManager.saveLoudness(
                            mediaId = media.id,
                            data = midPreview,
                            sourcePlatform = platform,
                            qualityLevel = qualityLevel,
                            fileSignature = fileSignature
                        )
                        scope.launch(Dispatchers.Main) {
                            val usbBypassMain = isUsbBitPerfectActive()
                            val canApplyUi = _currentMedia.value?.id == media.id &&
                                ThemePrefs.volumeNormalizationEnabled &&
                                (usbBypassMain || (!loudnessAudioProcessor.isFinalLocked &&
                                    midPreview.source.priority >= loudnessAudioProcessor.currentSource.priority))
                            if (canApplyUi) {
                                val target = ThemePrefs.effectiveTargetLoudnessLufs
                                val negOnly = ThemePrefs.loudnessNegativeGainOnly
                                val gain = EbuR128Calculator.computeGain(
                                    loudness = midPreview,
                                    targetLufs = target,
                                    peakLimitEnabled = ThemePrefs.loudnessPeakLimitEnabled,
                                    negativeGainOnly = negOnly
                                )
                                if (!usbBypassMain) {
                                    loudnessAudioProcessor.setStaticGain(
                                        gain.effectiveGainDb,
                                        gain.linearMultiplier,
                                        isFinal = false,
                                        smoothSec = 0.5,
                                        source = midPreview.source
                                    )
                                }
                                _loudnessState.value = LoudnessNormalizationState(
                                    isEnabled = true,
                                    targetLufs = target,
                                    currentMediaTitle = media.title,
                                    sourceLoudnessLufs = midPreview.integratedLufs,
                                    sourcePeakDb = midPreview.peakDb,
                                    appliedGainDb = gain.effectiveGainDb,
                                    linearMultiplier = if (usbBypassMain) 1f else gain.linearMultiplier,
                                    isPeakLimited = gain.isPeakLimited,
                                    isNegativeGainOnly = negOnly,
                                    isBypassedForUsbExclusive = usbBypassMain,
                                    source = midPreview.source,
                                    upcomingAverageLufs = upcomingAverageLufs,
                                    prefetchedCount = upcomingPrefetchedCount,
                                    prefetchedTotalCount = upcomingPrefetchedTotalCount,
                                    isInterTrackWaiting = isInterTrackWaiting
                                )
                            }
                        }
                    }
                }
            )

            if (sparseAnalysis != null && isActive) {
                val finalData = sparseAnalysis.loudnessData
                loudnessManager.saveLoudness(
                    mediaId = media.id,
                    data = finalData,
                    sourcePlatform = platform,
                    qualityLevel = qualityLevel,
                    fileSignature = fileSignature
                )
                if (media is PlayableMedia.LocalNcm && media.isNcm && effectiveSourceTypeFor(media) == PlaylistSourceType.ONLINE) {
                    val musicId = runCatching {
                        NcmDataSource.scanMetadata(context.contentResolver, Uri.parse(media.uri))?.first?.musicId?.toString()
                    }.getOrNull()
                    if (!musicId.isNullOrBlank() && musicId != "0" && musicId != media.id) {
                        loudnessManager.saveLoudness(
                            mediaId = musicId,
                            data = finalData,
                            sourcePlatform = LoudnessManager.PLATFORM_NETEASE
                        )
                    }
                }
                withContext(Dispatchers.Main) {
                    if (_currentMedia.value?.id == media.id &&
                        ThemePrefs.volumeNormalizationEnabled
                    ) {
                        val usbBypassMain = isUsbBitPerfectActive()
                        val target = ThemePrefs.effectiveTargetLoudnessLufs
                        val negOnly = ThemePrefs.loudnessNegativeGainOnly
                        val gain = if (usbBypassMain) {
                            EbuR128Calculator.computeGain(
                                loudness = finalData,
                                targetLufs = target,
                                peakLimitEnabled = ThemePrefs.loudnessPeakLimitEnabled,
                                negativeGainOnly = negOnly
                            )
                        } else {
                            // 1.2s 对数斜坡无缝交接至锁定静态增益
                            loudnessAudioProcessor.handoffToStaticGain(
                                loudness = finalData,
                                rampDurationSec = LoudnessAudioProcessor.HANDOFF_RAMP_SEC
                            )
                        }
                        _loudnessState.value = LoudnessNormalizationState(
                            isEnabled = true,
                            targetLufs = target,
                            currentMediaTitle = media.title,
                            sourceLoudnessLufs = finalData.integratedLufs,
                            sourcePeakDb = finalData.peakDb,
                            appliedGainDb = gain.effectiveGainDb,
                            linearMultiplier = if (usbBypassMain) 1f else gain.linearMultiplier,
                            isPeakLimited = gain.isPeakLimited,
                            isNegativeGainOnly = negOnly,
                            isBypassedForUsbExclusive = usbBypassMain,
                            source = finalData.source,
                            upcomingAverageLufs = upcomingAverageLufs,
                            prefetchedCount = upcomingPrefetchedCount,
                            prefetchedTotalCount = upcomingPrefetchedTotalCount,
                            isInterTrackWaiting = isInterTrackWaiting
                        )
                        val totalSegs = sparseAnalysis.keptSegmentIndices.size + sparseAnalysis.filteredSegmentIndices.size
                        AppLogger.i(
                            "[AME_LOUDNESS]",
                            "Tier 2 handoff locked (${finalData.source.label}, usbBypass=$usbBypassMain): '${media.title}', " +
                                "lufs=${finalData.integratedLufs} (keptSeg=${sparseAnalysis.keptSegmentIndices.size}/$totalSegs, LRA=${sparseAnalysis.estimatedLraLu} LU), " +
                                "peak=${finalData.peakDb} dBTP, gain=${gain.effectiveGainDb} dB"
                        )
                    }
                }
            } else if (isActive && !loudnessAudioProcessor.isFinalLocked && !isUsbBitPerfectActive()) {
                // Tier 2 不可用（如流媒体不支持 HTTP Range），保持 Tier 3 实时前瞻 AGC + Freeze Gate 兜底
                withContext(Dispatchers.Main) {
                    if (_currentMedia.value?.id == media.id &&
                        ThemePrefs.volumeNormalizationEnabled &&
                        !isUsbBitPerfectActive() &&
                        !loudnessAudioProcessor.isFinalLocked
                    ) {
                        _loudnessState.value = _loudnessState.value.copy(
                            source = LoudnessSource.REALTIME_AGC,
                            isNegativeGainOnly = ThemePrefs.loudnessNegativeGainOnly,
                            isBypassedForUsbExclusive = false
                        )
                    }
                }
                AppLogger.i("[AME_LOUDNESS]", "Tier 2 sparse range unavailable for '${media.title}', staying on Tier 3 Look-ahead AGC + Freeze Gate")
            }
            } finally {
                if (activeTier2ScanMediaId == media.id) {
                    activeTier2ScanMediaId = null
                }
            }
        }
    }

    private fun applyLoudnessNormalization(media: PlayableMedia? = _currentMedia.value) {
        updateAudioOffloadPreferences()
        val isEnabled = ThemePrefs.volumeNormalizationEnabled
        val targetLufs = ThemePrefs.effectiveTargetLoudnessLufs
        val peakLimitEnabled = ThemePrefs.loudnessPeakLimitEnabled
        val negativeGainOnly = ThemePrefs.loudnessNegativeGainOnly
        val usbBypass = isUsbBitPerfectActive()

        loudnessAudioProcessor.updateSettings(
            enabled = isEnabled,
            target = targetLufs,
            peakLimit = peakLimitEnabled,
            negativeGainOnly = negativeGainOnly,
            usbExclusiveBypass = usbBypass
        )

        if (media == null || !isEnabled) {
            scanJob?.cancel()
            loudnessJob?.cancel()
            _loudnessState.value = LoudnessNormalizationState(
                isEnabled = isEnabled,
                targetLufs = targetLufs,
                currentMediaTitle = media?.title,
                isNegativeGainOnly = negativeGainOnly,
                isBypassedForUsbExclusive = usbBypass,
                upcomingAverageLufs = upcomingAverageLufs,
                prefetchedCount = upcomingPrefetchedCount,
                prefetchedTotalCount = upcomingPrefetchedTotalCount,
                isInterTrackWaiting = isInterTrackWaiting
            )
            return
        }

        if (usbBypass) {
            val prev = _loudnessState.value
            val preserveSameTrack = prev.currentMediaTitle == media.title && prev.sourceLoudnessLufs != null
            _loudnessState.value = if (preserveSameTrack) {
                prev.copy(
                    isEnabled = true,
                    targetLufs = targetLufs,
                    linearMultiplier = 1f,
                    isNegativeGainOnly = negativeGainOnly,
                    isBypassedForUsbExclusive = true,
                    upcomingAverageLufs = upcomingAverageLufs,
                    prefetchedCount = upcomingPrefetchedCount,
                    prefetchedTotalCount = upcomingPrefetchedTotalCount,
                    isInterTrackWaiting = isInterTrackWaiting
                )
            } else {
                LoudnessNormalizationState(
                    isEnabled = true,
                    targetLufs = targetLufs,
                    currentMediaTitle = media.title,
                    appliedGainDb = 0f,
                    linearMultiplier = 1f,
                    isPeakLimited = false,
                    isNegativeGainOnly = negativeGainOnly,
                    isBypassedForUsbExclusive = true,
                    upcomingAverageLufs = upcomingAverageLufs,
                    prefetchedCount = upcomingPrefetchedCount,
                    prefetchedTotalCount = upcomingPrefetchedTotalCount,
                    isInterTrackWaiting = isInterTrackWaiting
                )
            }
        }

        loudnessJob?.cancel()
        loudnessJob = scope.launch {
            val details = resolvedDetailsCache[media.id]
            val sourceType = effectiveSourceTypeFor(media)
            val qLevel = if (media is PlayableMedia.LocalNcm) "local" else details?.level.orEmpty()
            val fileSig = if (media is PlayableMedia.LocalNcm) resolveLocalFileSignature(media) else details?.fileSignature.orEmpty()
            val loudnessData = loudnessManager.getLoudness(
                media = media,
                qualityLevel = qLevel,
                fileSignature = fileSig,
                sourceType = sourceType
            )

            val activeUsbBypass = isUsbBitPerfectActive()
            if (loudnessData != null && loudnessData.source != LoudnessSource.DEFAULT_FALLBACK) {
                val gainResult = EbuR128Calculator.computeGain(
                    loudness = loudnessData,
                    targetLufs = targetLufs,
                    peakLimitEnabled = peakLimitEnabled,
                    negativeGainOnly = negativeGainOnly
                )

                val isLocked = loudnessData.source.isFinalLocked
                if (!activeUsbBypass) {
                    if (loudnessAudioProcessor.currentMediaId != media.id || loudnessAudioProcessor.staticGainDb == null) {
                        loudnessAudioProcessor.resetForTrack(media.id, loudnessData)
                    } else {
                        loudnessAudioProcessor.setStaticGain(
                            gainResult.effectiveGainDb,
                            gainResult.linearMultiplier,
                            isFinal = isLocked,
                            smoothSec = 0.25,
                            source = loudnessData.source
                        )
                    }
                }

                _loudnessState.value = LoudnessNormalizationState(
                    isEnabled = true,
                    targetLufs = targetLufs,
                    currentMediaTitle = media.title,
                    sourceLoudnessLufs = loudnessData.integratedLufs,
                    sourcePeakDb = loudnessData.peakDb,
                    appliedGainDb = gainResult.effectiveGainDb,
                    linearMultiplier = if (activeUsbBypass) 1f else gainResult.linearMultiplier,
                    isPeakLimited = gainResult.isPeakLimited,
                    isNegativeGainOnly = negativeGainOnly,
                    isBypassedForUsbExclusive = activeUsbBypass,
                    source = loudnessData.source,
                    upcomingAverageLufs = upcomingAverageLufs,
                    prefetchedCount = upcomingPrefetchedCount,
                    prefetchedTotalCount = upcomingPrefetchedTotalCount,
                    isInterTrackWaiting = isInterTrackWaiting
                )
                AppLogger.i(
                    "[AME_LOUDNESS]",
                    "Applied ${loudnessData.source.tierLabel} (${loudnessData.source.label}, usbBypass=$activeUsbBypass): track='${media.title}', " +
                        "source=${loudnessData.integratedLufs} LUFS, target=$targetLufs LUFS, gain=${gainResult.effectiveGainDb} dB, negOnly=$negativeGainOnly"
                )

                // 若当前仅为预热初判，后台继续完成 Tier 2 11×3s 稀疏探测并 1.2s 无缝锁定
                if (!isLocked) {
                    scanTrackLoudnessTier2(media, deferForFirstFrame = media is PlayableMedia.Online)
                }
            } else {
                val avg = upcomingAverageLufs
                if (avg != null) {
                    val prior = LoudnessData(avg, 1.0f, LoudnessSource.QUEUE_AVERAGE)
                    val priorGain = EbuR128Calculator.computeGain(
                        loudness = prior,
                        targetLufs = targetLufs,
                        peakLimitEnabled = peakLimitEnabled,
                        negativeGainOnly = negativeGainOnly
                    )
                    if (!activeUsbBypass) {
                        loudnessAudioProcessor.resetForTrack(media.id, prior)
                    }
                    _loudnessState.value = LoudnessNormalizationState(
                        isEnabled = true,
                        targetLufs = targetLufs,
                        currentMediaTitle = media.title,
                        sourceLoudnessLufs = prior.integratedLufs,
                        sourcePeakDb = null,
                        appliedGainDb = priorGain.effectiveGainDb,
                        linearMultiplier = if (activeUsbBypass) 1f else priorGain.linearMultiplier,
                        isPeakLimited = priorGain.isPeakLimited,
                        isNegativeGainOnly = negativeGainOnly,
                        isBypassedForUsbExclusive = activeUsbBypass,
                        source = LoudnessSource.QUEUE_AVERAGE,
                        upcomingAverageLufs = avg,
                        prefetchedCount = upcomingPrefetchedCount,
                        prefetchedTotalCount = upcomingPrefetchedTotalCount,
                        isInterTrackWaiting = isInterTrackWaiting
                    )
                } else if (activeUsbBypass) {
                    _loudnessState.value = LoudnessNormalizationState(
                        isEnabled = true,
                        targetLufs = targetLufs,
                        currentMediaTitle = media.title,
                        appliedGainDb = 0f,
                        linearMultiplier = 1f,
                        isNegativeGainOnly = negativeGainOnly,
                        isBypassedForUsbExclusive = true,
                        source = LoudnessSource.DEFAULT_FALLBACK,
                        upcomingAverageLufs = upcomingAverageLufs,
                        prefetchedCount = upcomingPrefetchedCount,
                        prefetchedTotalCount = upcomingPrefetchedTotalCount,
                        isInterTrackWaiting = isInterTrackWaiting
                    )
                } else {
                    val alreadyArmedTier3 = loudnessAudioProcessor.currentMediaId == media.id &&
                        loudnessAudioProcessor.isRealtimeAgcRunning
                    if (!alreadyArmedTier3) {
                        loudnessAudioProcessor.resetForTrack(media.id, null)
                    }
                    _loudnessState.value = LoudnessNormalizationState(
                        isEnabled = true,
                        targetLufs = targetLufs,
                        currentMediaTitle = media.title,
                        appliedGainDb = if (alreadyArmedTier3) loudnessAudioProcessor.currentGainDbLive else 0f,
                        linearMultiplier = if (alreadyArmedTier3) loudnessAudioProcessor.currentMultiplier else 1f,
                        isNegativeGainOnly = negativeGainOnly,
                        isBypassedForUsbExclusive = false,
                        source = LoudnessSource.REALTIME_AGC,
                        upcomingAverageLufs = upcomingAverageLufs,
                        prefetchedCount = upcomingPrefetchedCount,
                        prefetchedTotalCount = upcomingPrefetchedTotalCount,
                        isInterTrackWaiting = isInterTrackWaiting
                    )
                }
                AppLogger.i("[AME_LOUDNESS]", "P0/Tier 1 miss for '${media.title}' (usbBypass=$activeUsbBypass), launching Tier 2 11x3s sparse scan")
                scanTrackLoudnessTier2(media, deferForFirstFrame = media is PlayableMedia.Online)
            }
        }
    }

    /**
     * 提取未来最多 [count] 首待播曲目（兼容顺序、列表循环与随机播放）；count <= 0 时返回空列表。
     */
    private fun getUpcomingTracks(count: Int = ThemePrefs.loudnessPrefetchCount): List<PlayableMedia> {
        val safeCount = loudnessManager.resolvePrefetchLimit(count)
        val list = _playlist.value
        if (safeCount <= 0 || list.size <= 1) return emptyList()

        val result = mutableListOf<PlayableMedia>()
        val seenIds = HashSet<String>()
        _currentMedia.value?.id?.let { seenIds.add(it) }

        val timeline = exoPlayer.currentTimeline
        if (!timeline.isEmpty && exoPlayer.mediaItemCount > 0) {
            var idx = exoPlayer.currentMediaItemIndex
            val repeat = exoPlayer.repeatMode
            val shuffle = exoPlayer.shuffleModeEnabled
            for (step in 0 until safeCount) {
                val nextIdx = timeline.getNextWindowIndex(idx, repeat, shuffle)
                if (nextIdx == C.INDEX_UNSET || nextIdx == exoPlayer.currentMediaItemIndex) break
                val mediaId = exoPlayer.getMediaItemAt(nextIdx).mediaId
                val media = mediaMap[mediaId] ?: list.getOrNull(nextIdx)
                if (media != null && seenIds.add(media.id)) {
                    result.add(media)
                }
                idx = nextIdx
            }
        }

        if (result.isEmpty()) {
            val curIdx = _currentIndex.value
            for (offset in 1..safeCount) {
                val nextIdx = curIdx + offset
                val media = if (nextIdx < list.size) {
                    list[nextIdx]
                } else if (_repeatMode.value == RepeatMode.ALL && list.isNotEmpty()) {
                    list[nextIdx % list.size]
                } else {
                    null
                }
                if (media != null && seenIds.add(media.id)) {
                    result.add(media)
                }
            }
        }
        return result
    }

    /**
     * 按配置（0..20 首，0 表示禁用）在后台预获取并预计算未来待播歌曲的响度与平均响度基准（提前写入 P0 SQLite 缓存）
     */
    private fun prefetchUpcomingTracksLoudness() {
        val prefetchCount = loudnessManager.resolvePrefetchLimit(ThemePrefs.loudnessPrefetchCount)
        val normalizationEnabled = ThemePrefs.volumeNormalizationEnabled
        val upcoming = if (normalizationEnabled && prefetchCount > 0) {
            getUpcomingTracks(prefetchCount)
        } else {
            emptyList()
        }

        stageNextTrackLoudness()

        prefetchLoudnessJob = loudnessManager.prefetchUpcomingTracks(
            scope = scope,
            upcomingTracks = upcoming,
            sourceType = _playlistSourceType.value,
            normalizationEnabled = normalizationEnabled,
            prefetchCount = prefetchCount,
            onStatusUpdated = { status ->
                upcomingAverageLufs = status.upcomingAverageLufs
                upcomingPrefetchedCount = status.prefetchedCount
                upcomingPrefetchedTotalCount = status.totalCount
                scope.launch(Dispatchers.Main.immediate) {
                    stageNextTrackLoudness()
                    _loudnessState.value = _loudnessState.value.copy(
                        upcomingAverageLufs = status.upcomingAverageLufs,
                        prefetchedCount = status.prefetchedCount,
                        prefetchedTotalCount = status.totalCount
                    )
                }
            }
        ) { track ->
            val cachedDetails = resolvedDetailsCache[track.id]
            val trackSourceType = effectiveSourceTypeFor(track)
            val qLevel = if (track is PlayableMedia.LocalNcm) "local" else cachedDetails?.level.orEmpty()
            val fileSig = if (track is PlayableMedia.LocalNcm) resolveLocalFileSignature(track) else cachedDetails?.fileSignature.orEmpty()
            var resolved = loudnessManager.getLoudness(
                media = track,
                qualityLevel = qLevel,
                fileSignature = fileSig,
                sourceType = trackSourceType
            )

            if (track is PlayableMedia.Online) {
                val needUrl = resolvedUrlCache[track.id].isNullOrBlank()
                if (needUrl || resolved == null) {
                    val details = resolveOnlineSongDetails(track)
                    if (details != null) {
                        val cloudLoudness = loudnessManager.registerOnlineLoudness(
                            songId = track.id,
                            gainDb = details.gain,
                            peak = details.peak,
                            vdDb = details.vdDb,
                            isFreeTrial = details.isFreeTrial,
                            qualityLevel = details.level.orEmpty(),
                            fileSignature = details.fileSignature
                        )
                        if (cloudLoudness != null) {
                            resolved = cloudLoudness
                        } else if (resolved == null) {
                            val sparse = Akari.NCM.player.core.loudness.TrackLoudnessScanner.scanTrackSparse11x3s(
                                context = context,
                                dataSource = details.url
                            )?.loudnessData
                            if (sparse != null && kotlinx.coroutines.currentCoroutineContext().isActive) {
                                loudnessManager.saveLoudness(
                                    mediaId = track.id,
                                    data = sparse,
                                    sourcePlatform = LoudnessManager.PLATFORM_NETEASE,
                                    qualityLevel = details.level.orEmpty(),
                                    fileSignature = details.fileSignature
                                )
                                resolved = sparse
                            }
                        }
                    }
                }
            } else if (track is PlayableMedia.LocalNcm && resolved == null) {
                val sparse = Akari.NCM.player.core.loudness.TrackLoudnessScanner.scanTrackSparse11x3s(
                    context = context,
                    dataSource = track.uri
                )?.loudnessData
                if (sparse != null && kotlinx.coroutines.currentCoroutineContext().isActive) {
                    loudnessManager.saveLoudness(
                        mediaId = track.id,
                        data = sparse,
                        sourcePlatform = LoudnessManager.PLATFORM_LOCAL,
                        qualityLevel = "local",
                        fileSignature = resolveLocalFileSignature(track)
                    )
                    resolved = sparse
                }
            }
            resolved
        }
    }

    /**
     * 在每首歌之间执行 1 秒等候窗口，并在窗口内完成目标歌曲响度锁定后无延迟入耳起播
     */
    private fun startInterTrackWaitAndResume(media: PlayableMedia?) {
        interTrackWaitJob?.cancel()
        isInterTrackWaiting = true
        _loudnessState.value = _loudnessState.value.copy(isInterTrackWaiting = true)

        interTrackWaitJob = scope.launch {
            val waitStartMs = SystemClock.elapsedRealtime()
            try {
                if (ThemePrefs.volumeNormalizationEnabled && !isUsbBitPerfectActive() && media != null) {
                    withTimeoutOrNull(880L) {
                        withContext(Dispatchers.IO) {
                            val cachedDetails = resolvedDetailsCache[media.id]
                            val sourceType = effectiveSourceTypeFor(media)
                            val qLevel = if (media is PlayableMedia.LocalNcm) "local" else cachedDetails?.level.orEmpty()
                            val fileSig = if (media is PlayableMedia.LocalNcm) resolveLocalFileSignature(media) else cachedDetails?.fileSignature.orEmpty()
                            var data = loudnessManager.getLoudness(
                                media = media,
                                qualityLevel = qLevel,
                                fileSignature = fileSig,
                                sourceType = sourceType
                            )
                            if (data == null && media is PlayableMedia.Online) {
                                val details = cachedDetails ?: resolveOnlineSongDetails(media)
                                if (details != null) {
                                    data = loudnessManager.registerOnlineLoudness(
                                        songId = media.id,
                                        gainDb = details.gain,
                                        peak = details.peak,
                                        vdDb = details.vdDb,
                                        isFreeTrial = details.isFreeTrial,
                                        qualityLevel = details.level.orEmpty(),
                                        fileSignature = details.fileSignature
                                    )
                                    if (data == null) {
                                        data = Akari.NCM.player.core.loudness.TrackLoudnessScanner.scanTrackFast(context, details.url)
                                        if (data != null) {
                                            loudnessManager.saveLoudness(
                                                mediaId = media.id,
                                                data = data,
                                                sourcePlatform = LoudnessManager.PLATFORM_NETEASE,
                                                qualityLevel = details.level.orEmpty(),
                                                fileSignature = details.fileSignature
                                            )
                                        }
                                    }
                                }
                            } else if (data == null && media is PlayableMedia.LocalNcm) {
                                data = Akari.NCM.player.core.loudness.TrackLoudnessScanner.scanTrackFast(context, media.uri)
                                if (data != null) {
                                    loudnessManager.saveLoudness(
                                        mediaId = media.id,
                                        data = data,
                                        sourcePlatform = LoudnessManager.PLATFORM_LOCAL,
                                        qualityLevel = "local",
                                        fileSignature = fileSig
                                    )
                                }
                            }
                            if (data != null) {
                                loudnessAudioProcessor.resetForTrack(media.id, data)
                            }
                        }
                    }
                }

                val elapsed = SystemClock.elapsedRealtime() - waitStartMs
                val remainingMs = INTER_TRACK_GAP_MS - elapsed
                if (remainingMs > 0L) {
                    delay(remainingMs)
                }
            } finally {
                isInterTrackWaiting = false
                _loudnessState.value = _loudnessState.value.copy(isInterTrackWaiting = false)
            }

            if (_currentMedia.value?.id == media?.id || media == null) {
                applyLoudnessNormalization(media)
                interTrackWaitJob = null
                play()
            } else {
                interTrackWaitJob = null
            }
        }
    }

    /**
     * 带 1 秒曲间等候过渡的切歌执行器
     */
    private fun transitionToTrackWithGap(performSeek: () -> Unit) {
        ensureActive()
        interTrackWaitJob?.cancel()
        fadeJob?.cancel()
        isFadingOut = false
        // 在暂停与切歌回调触发前先进入曲间等待态，防止 AmePlaybackService 瞬时退前台导致被 LMK 回收
        isInterTrackWaiting = true
        _loudnessState.value = _loudnessState.value.copy(isInterTrackWaiting = true)
        exoPlayer.pause()
        performSeek()
        exoPlayer.prepare()
        val idx = exoPlayer.currentMediaItemIndex
        val targetMedia = exoPlayer.currentMediaItem?.mediaId?.let { mediaMap[it] }
            ?: _playlist.value.getOrNull(idx)
        _currentIndex.value = idx
        _currentMedia.value = targetMedia
        _currentPositionMs.value = 0L
        prepareLoudnessSync(targetMedia)
        startInterTrackWaitAndResume(targetMedia)
    }

    private fun updateCurrentLyricForPosition(positionMs: Long): Boolean {
        val lines = _currentLyricsResult.value.lines
        val newLine = if (lines.isEmpty()) {
            null
        } else {
            val idx = lines.indexOfLast { it.timeMs <= positionMs }.let { if (it == -1) 0 else it }
            lines.getOrNull(idx)
        }
        val changed = _currentLyricState.value != newLine
        if (changed) {
            _currentLyricState.value = newLine
        }
        return changed
    }

    private fun updateAudioOffloadPreferences(media: PlayableMedia? = _currentMedia.value) {
        val isHiResSampleRate = (exoPlayer.audioFormat?.sampleRate ?: 0) > 48_000
        val isHighQualityOnline = media is PlayableMedia.Online && sessionManager.getEffectiveQualityLevel().value.lowercase() in setOf(
            "hires", "jyeffect", "sky", "jymaster", "dolby"
        )
        val allowOffload = !ThemePrefs.volumeNormalizationEnabled &&
            !_eqState.value.isActive &&
            !isUsbBitPerfectActive() &&
            !isHiResSampleRate &&
            !isHighQualityOnline
        val targetMode = if (allowOffload) {
            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
        } else {
            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
        }
        val currentMode = exoPlayer.trackSelectionParameters.audioOffloadPreferences.audioOffloadMode
        if (currentMode != targetMode) {
            val offloadPrefs = TrackSelectionParameters.AudioOffloadPreferences.Builder()
                .setAudioOffloadMode(targetMode)
                .build()
            runCatching {
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                    .buildUpon()
                    .setAudioOffloadPreferences(offloadPrefs)
                    .build()
            }
        }
    }

    private fun updateWakeModeForMedia(media: PlayableMedia?) {
        val targetWakeMode = if (media is PlayableMedia.Online) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL
        runCatching { exoPlayer.setWakeMode(targetWakeMode) }
        updateAudioOffloadPreferences(media)
    }

    private fun syncEffectiveDuration(player: Player, media: PlayableMedia?): Long {
        val resolvedDetails = if (media is PlayableMedia.Online) resolvedDetailsCache[media.id] else null
        val localInfo = if (media is PlayableMedia.LocalNcm) localFormatInfoCache[media.uri] else null
        val probedMs = media?.let { probedDurationCache[it.id] }
        val effective = PlaybackSeekSupport.resolveEffectiveDurationMs(
            playerDurationMs = player.duration,
            media = media,
            resolvedDetails = resolvedDetails,
            probedDurationMs = probedMs,
            audioFormatInfo = localInfo
        )
        if (_durationMs.value != effective) {
            _durationMs.value = effective
        }
        return effective
    }

    private fun probeFallbackDurationAsync(media: PlayableMedia) {
        if (probedDurationCache.containsKey(media.id)) return
        durationProbeJob?.cancel()
        durationProbeJob = scope.launch(Dispatchers.IO) {
            val probedMs = withTimeoutOrNull(5_000L) {
                runCatching {
                    val retriever = android.media.MediaMetadataRetriever()
                    try {
                        when (media) {
                            is PlayableMedia.LocalNcm -> {
                                val uri = Uri.parse(media.uri)
                                if (media.isNcm) {
                                    retriever.setDataSource(Akari.NCM.player.data.NcmMediaDataSource(context, uri))
                                } else if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                                    retriever.setDataSource(uri.path)
                                } else {
                                    retriever.setDataSource(context, uri)
                                }
                            }
                            is PlayableMedia.Online -> {
                                val url = resolvedUrlCache[media.id] ?: return@runCatching 0L
                                retriever.setDataSource(url, mapOf("User-Agent" to "AmePlayer/1.0"))
                            }
                        }
                        retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull()
                            ?.takeIf { it > 0L } ?: 0L
                    } finally {
                        runCatching { retriever.release() }
                    }
                }.getOrDefault(0L)
            } ?: 0L

            if (probedMs > 0L) {
                probedDurationCache[media.id] = probedMs
                withContext(Dispatchers.Main) {
                    if (_currentMedia.value?.id == media.id) {
                        val resolved = syncEffectiveDuration(exoPlayer, media)
                        if (resolved > 0L) {
                            playHistoryReporter.onDurationKnown(media, resolved)
                            val currentItem = exoPlayer.currentMediaItem
                            if (currentItem != null && (currentItem.mediaMetadata.durationMs ?: 0L) <= 0L) {
                                val updatedMeta = currentItem.mediaMetadata.buildUpon()
                                    .setDurationMs(resolved)
                                    .build()
                                MediaMetadataHelper.updateCurrentPlayingMetadata(
                                    player = exoPlayer,
                                    mediaId = currentItem.mediaId,
                                    updatedMetadata = updatedMeta
                                )
                            }
                            syncIslandState()
                        }
                    }
                }
            }
        }
    }

    private fun onTrackChanged(currentMedia: PlayableMedia?) {
        updateWakeModeForMedia(currentMedia)
        if (currentMedia == null) {
            activeTrackTaskKey = null
            lyricLoadJob?.cancel()
            artworkLoadJob?.cancel()
            localFormatInspectJob?.cancel()
            durationProbeJob?.cancel()
            _currentLyricState.value = null
            _currentLyricsResult.value = LyricResult(emptyList(), LyricSource.NONE)
            currentArtworkBitmap = null
            islandManager.cancelIsland()
            return
        }

        val effectiveSourceType = effectiveSourceTypeFor(currentMedia)
        val taskKey = "${currentMedia.id}|${effectiveSourceType.name}|${(currentMedia as? PlayableMedia.LocalNcm)?.uri.orEmpty()}"
        if (activeTrackTaskKey == taskKey && artworkLoadJob?.isActive == true) {
            return
        }

        activeTrackTaskKey = taskKey
        lyricLoadJob?.cancel()
        artworkLoadJob?.cancel()
        localFormatInspectJob?.cancel()
        durationProbeJob?.cancel()
        _currentLyricState.value = null
        _currentLyricsResult.value = LyricResult(emptyList(), LyricSource.NONE)
        currentArtworkBitmap = null

        if (currentMedia is PlayableMedia.LocalNcm) {
            val cached = localFormatInfoCache[currentMedia.uri]
            if (cached != null) {
                _audioFormatInfo.value = cached
                syncEffectiveDuration(exoPlayer, currentMedia)
            } else {
                // 切到本地歌曲时清除上一首在线歌曲残留的 qualityLevel，并异步解析保存文件头信息
                _audioFormatInfo.value = Akari.NCM.player.core.AudioFormatInfo(
                    mimeType = currentMedia.format.mimeType,
                    qualityLevel = null
                )
                localFormatInspectJob = scope.launch(Dispatchers.IO) {
                    val inspected = LocalAudioFileInspector.inspect(context, currentMedia)
                    if (inspected != null) {
                        localFormatInfoCache[currentMedia.uri] = inspected
                        withContext(Dispatchers.Main) {
                            val active = _currentMedia.value
                            if (active is PlayableMedia.LocalNcm && active.uri == currentMedia.uri) {
                                _audioFormatInfo.value = mergeLocalWithExoFormat(inspected, exoPlayer.audioFormat)
                                syncEffectiveDuration(exoPlayer, active)
                            }
                        }
                    }
                }
            }
        }

        // 1. 异步加载当前曲目的歌词（严格遵循云端歌单 / 本地歌单信息获取优先级）
        lyricLoadJob = scope.launch {
            val loaded = runCatching { lyricsManager.loadLyrics(currentMedia, effectiveSourceType) }
                .getOrDefault(LyricResult(emptyList(), LyricSource.NONE))
            if (_currentMedia.value?.id == currentMedia.id) {
                _currentLyricsResult.value = loaded
                updateCurrentLyricForPosition(exoPlayer.currentPosition)
                syncIslandState()
            }
        }

        // 2. 异步解析封面并写入 MediaSession MediaMetadata：
        // - 本地歌单（PlaylistSourceType.LOCAL）：仅通过文件名匹配同目录封面（.jpg/.jpeg/.png/.webp），不读内嵌、不查云端、不搜索；
        // - 云端歌单（PlaylistSourceType.ONLINE）：
        //   1) 若匹配到本地文件，优先读取本地文件自身内嵌封面；
        //   2) 其次读取云端封面（曲目自带 coverUrl / NCM albumPic / 按精确 songId 获取），不通过歌名搜索。
        artworkLoadJob = scope.launch(Dispatchers.IO) {
            try {
                var finalCoverUrl: String? = null
                var localCoverBytes: ByteArray? = null
                var preDecodedBitmap: Bitmap? = null

                if (effectiveSourceType == PlaylistSourceType.LOCAL) {
                    if (currentMedia is PlayableMedia.LocalNcm) {
                        if (currentMedia.hasEmbeddedNcmMetadata) {
                            val coverDir = File(context.cacheDir, "covers")
                            if (!coverDir.exists()) coverDir.mkdirs()
                            val embeddedCacheFile = File(coverDir, "embedded_v2_${currentMedia.uri.hashCode()}.jpg")
                            val embeddedBytes = LocalMediaMetadataHelper.extractEmbeddedCoverBytes(
                                context = context,
                                uri = Uri.parse(currentMedia.uri),
                                isNcm = currentMedia.isNcm
                            )
                            val decodedEmbedded = embeddedBytes?.takeIf { it.isNotEmpty() }?.let {
                                MediaMetadataHelper.decodeSafeBitmap(it)
                            }
                            if (embeddedBytes != null && decodedEmbedded != null) {
                                localCoverBytes = embeddedBytes
                                preDecodedBitmap = decodedEmbedded
                                runCatching { embeddedCacheFile.writeBytes(embeddedBytes) }
                                finalCoverUrl = "file://${embeddedCacheFile.absolutePath}"
                            } else {
                                val sibling = LocalMediaMetadataHelper.findSiblingCover(
                                    context = context,
                                    uri = Uri.parse(currentMedia.uri),
                                    fallbackTitle = currentMedia.title
                                )
                                if (sibling != null) {
                                    finalCoverUrl = sibling.first.toString()
                                    localCoverBytes = sibling.second
                                } else {
                                    finalCoverUrl = currentMedia.coverUrl
                                    localCoverBytes = null
                                }
                            }
                        } else {
                            val sibling = LocalMediaMetadataHelper.findSiblingCover(
                                context = context,
                                uri = Uri.parse(currentMedia.uri),
                                fallbackTitle = currentMedia.title
                            )
                            if (sibling != null) {
                                finalCoverUrl = sibling.first.toString()
                                localCoverBytes = sibling.second
                            } else {
                                // 本地歌单无同名封面文件时显式清空封面（不使用 NCM 云端 albumPic 或内嵌封面）
                                finalCoverUrl = null
                                localCoverBytes = null
                            }
                        }
                        if (finalCoverUrl != currentMedia.coverUrl || finalCoverUrl != _currentMedia.value?.coverUrl) {
                            val updatedMedia = currentMedia.copy(coverUrl = finalCoverUrl)
                            mediaMap[updatedMedia.id] = updatedMedia
                            withContext(Dispatchers.Main) {
                                if (_currentMedia.value?.id == updatedMedia.id) {
                                    _currentMedia.value = updatedMedia
                                }
                            }
                        }
                    }
                } else {
                    // 云端歌单模式：第 1 优先读取本地文件（如存在）自身的内嵌封面
                    finalCoverUrl = currentMedia.coverUrl
                    if (currentMedia is PlayableMedia.LocalNcm) {
                        val coverDir = File(context.cacheDir, "covers")
                        if (!coverDir.exists()) coverDir.mkdirs()
                        val uriHash = currentMedia.uri.hashCode()
                        // 清理旧版可能因 NCM 偏移错位写入的损坏缓存文件
                        val legacyCacheFile = File(coverDir, "embedded_${uriHash}.jpg")
                        if (legacyCacheFile.exists()) {
                            runCatching { legacyCacheFile.delete() }
                        }
                        val embeddedCacheFile = File(coverDir, "embedded_v2_${uriHash}.jpg")

                        val embeddedBytes = LocalMediaMetadataHelper.extractEmbeddedCoverBytes(
                            context = context,
                            uri = Uri.parse(currentMedia.uri),
                            isNcm = currentMedia.isNcm
                        )
                        val decodedEmbedded = embeddedBytes?.takeIf { it.isNotEmpty() }?.let {
                            MediaMetadataHelper.decodeSafeBitmap(it)
                        }
                        if (embeddedBytes != null && decodedEmbedded != null) {
                            localCoverBytes = embeddedBytes
                            preDecodedBitmap = decodedEmbedded
                            runCatching { embeddedCacheFile.writeBytes(embeddedBytes) }
                            finalCoverUrl = "file://${embeddedCacheFile.absolutePath}"
                        } else {
                            if (embeddedCacheFile.exists()) {
                                runCatching { embeddedCacheFile.delete() }
                            }
                            // 第 2 优先：读取云端封面（若已有非本地云端 URL 则沿用；否则仅按精确 ID 或 NCM 头补齐，绝不搜歌名）
                            if (finalCoverUrl.isNullOrBlank() || finalCoverUrl.startsWith("file://")) {
                                var cloudUrl: String? = null
                                if (currentMedia.isNcm) {
                                    cloudUrl = runCatching {
                                        NcmDataSource.scanMetadata(context.contentResolver, Uri.parse(currentMedia.uri))
                                            ?.first?.albumPic?.takeIf { it.isNotBlank() }
                                    }.getOrNull()
                                }
                                if (cloudUrl.isNullOrBlank()) {
                                    val exactId = currentMedia.id.takeIf { (it.toLongOrNull() ?: 0L) > 0L }
                                    if (exactId != null) {
                                        cloudUrl = runCatching {
                                            ncmApi.getSongDetails(listOf(exactId)).firstOrNull()?.coverUrl
                                        }.getOrNull()
                                    }
                                }
                                finalCoverUrl = cloudUrl
                            }
                        }

                        if (finalCoverUrl != currentMedia.coverUrl) {
                            val updatedMedia = currentMedia.copy(coverUrl = finalCoverUrl)
                            mediaMap[updatedMedia.id] = updatedMedia
                            withContext(Dispatchers.Main) {
                                if (_currentMedia.value?.id == updatedMedia.id) {
                                    _currentMedia.value = updatedMedia
                                }
                            }
                            AppLogger.i("[AME_ONLINE_PLAY]", "Resolved cloud-playlist cover for ${currentMedia.title}: $finalCoverUrl")
                        }
                    } else if (currentMedia is PlayableMedia.Online && !currentMedia.isCloudUnmatched && finalCoverUrl.isNullOrBlank()) {
                        val exactId = currentMedia.id.takeIf { (it.toLongOrNull() ?: 0L) > 0L }
                        if (exactId != null) {
                            finalCoverUrl = runCatching {
                                ncmApi.getSongDetails(listOf(exactId)).firstOrNull()?.coverUrl
                            }.getOrNull()
                            if (!finalCoverUrl.isNullOrBlank() && finalCoverUrl != currentMedia.coverUrl) {
                                val updatedMedia = currentMedia.copy(coverUrl = finalCoverUrl)
                                mediaMap[updatedMedia.id] = updatedMedia
                                withContext(Dispatchers.Main) {
                                    if (_currentMedia.value?.id == updatedMedia.id) {
                                        _currentMedia.value = updatedMedia
                                    }
                                }
                            }
                        }
                    }
                }

                // 解码 Bitmap 并生成压缩字节，确保 MediaSession 的 artworkData 与 artworkUri 同时就绪
                val bitmap: Bitmap? = when {
                    preDecodedBitmap != null -> preDecodedBitmap
                    localCoverBytes != null && localCoverBytes.isNotEmpty() -> {
                        MediaMetadataHelper.decodeSafeBitmap(localCoverBytes)
                    }
                    !finalCoverUrl.isNullOrBlank() -> {
                        val optimizedUrl = MediaMetadataHelper.optimizeNeteaseCoverUrl(finalCoverUrl)
                        val req = ImageRequest.Builder(context)
                            .data(optimizedUrl)
                            .size(Size(512, 512))
                            .allowHardware(false)
                            .build()
                        (context.imageLoader.execute(req).drawable as? BitmapDrawable)?.bitmap
                    }
                    else -> null
                }

                val artworkBytes = bitmap?.let { MediaMetadataHelper.bitmapToCompressedBytes(it) }
                    ?: localCoverBytes?.takeIf { it.isNotEmpty() }

                withContext(Dispatchers.Main) {
                    if (_currentMedia.value?.id == currentMedia.id) {
                        currentArtworkBitmap = bitmap
                        if (artworkBytes != null || finalCoverUrl != currentMedia.coverUrl) {
                            val updatedMetadata = MediaMetadataHelper.buildTrackMediaMetadata(
                                title = currentMedia.title,
                                artist = currentMedia.artist,
                                album = currentMedia.album,
                                durationMs = _durationMs.value.takeIf { it > 0 } ?: currentMedia.durationMs,
                                remoteArtworkUrl = finalCoverUrl,
                                localArtworkBytes = artworkBytes
                            )
                            MediaMetadataHelper.updateCurrentPlayingMetadata(
                                player = exoPlayer,
                                mediaId = currentMedia.id,
                                updatedMetadata = updatedMetadata
                            )
                            AppLogger.d(
                                "[AME_ONLINE_PLAY]",
                                "Updated MediaSession artwork for '${currentMedia.title}' ($effectiveSourceType): bytes=${artworkBytes?.size ?: 0}, uri=$finalCoverUrl"
                            )
                        }
                        syncIslandState()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.e("[AME_ONLINE_PLAY]", "Failed to resolve cover/metadata for media session", e)
            }
        }
    }

    /**
     * 统一的媒体实况通知与状态同步入口：
     * 处于运行状态（已加载曲目且未退出）时持续发布与刷新实况通知，
     * 配合 AmePlaybackService 前台服务保障 MediaSession 与系统媒体控件长效保活。
     */
    fun syncIslandState() {
        if (!isLiveIslandEnabled) {
            islandManager.cancelIsland()
            return
        }

        val playbackState = exoPlayer.playbackState
        val isRunning = playbackState != Player.STATE_IDLE &&
            playbackState != Player.STATE_ENDED &&
            exoPlayer.mediaItemCount > 0

        if (!isRunning) {
            islandManager.cancelIsland()
            return
        }

        val currentMedia = _currentMedia.value
        val mediaMetadata = exoPlayer.currentMediaItem?.mediaMetadata
        val title = mediaMetadata?.title?.toString().orEmpty().ifBlank { currentMedia?.title.orEmpty() }
        val artist = mediaMetadata?.artist?.toString().orEmpty().ifBlank { currentMedia?.artist.orEmpty() }

        if (title.isBlank()) {
            islandManager.cancelIsland()
            return
        }

        val currentLyric = _currentLyricState.value?.text.orEmpty()
        val currentTrans = _currentLyricState.value?.translation
        val duration = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0 }
            ?: _durationMs.value.takeIf { it > 0 }
            ?: currentMedia?.durationMs?.takeIf { it > 0 }
            ?: 0L

        islandManager.postOrUpdateIsland(
            songTitle = title,
            artist = artist,
            currentLyric = currentLyric,
            currentTranslation = currentTrans,
            currentPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
            durationMs = duration.coerceAtLeast(0L),
            coverBitmap = currentArtworkBitmap,
            contentIntent = buildOpenPlayerPendingIntent()
        )
    }

    private fun ensurePlaybackServiceStarted(requireForeground: Boolean = false) {
        val intent = Intent(context, AmePlaybackService::class.java).apply {
            if (requireForeground) {
                action = AmePlaybackService.ACTION_START_FOREGROUND_PLAYBACK
            }
        }
        runCatching {
            if (requireForeground) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
        }.onFailure { e ->
            AppLogger.w("[AME_SERVICE]", "Failed to start AmePlaybackService (fg=$requireForeground): ${e.message}")
            if (requireForeground) {
                runCatching { context.startService(Intent(context, AmePlaybackService::class.java)) }
            }
        }
    }

    private fun buildOpenPlayerPendingIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("open_player", true)
        }
        return PendingIntent.getActivity(
            context,
            IslandLiveNotificationManager.NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun applyAudioFormatFromResolvedDetails(details: Akari.NCM.player.api.ResolvedSongUrl) {
        val sampleRate = details.sampleRate.takeIf { it != null && it > 0 } ?: 44100
        val isFlac = details.formatType?.equals("flac", ignoreCase = true) == true
        val isMp3 = details.formatType?.equals("mp3", ignoreCase = true) == true || (!isFlac && details.url.contains(".mp3", ignoreCase = true))
        val isAac = details.formatType?.equals("aac", ignoreCase = true) == true || details.formatType?.equals("m4a", ignoreCase = true) == true

        // 精确判定真实位深：有损压缩（MP3/AAC）源文件均为 16-bit 精度；
        // FLAC 无损若属于高解析档位、采样率 > 48kHz，或 44.1kHz 下码率超过 16-bit PCM 上限 (1411.2 kbps) 则判定为 24-bit
        val resolvedBitrateKbps = details.bitrate ?: 0
        val bitDepth = when {
            isFlac && (
                details.level.equals("hires", ignoreCase = true) ||
                    details.level.equals("jymaster", ignoreCase = true) ||
                    details.level.equals("jyeffect", ignoreCase = true) ||
                    sampleRate > 48000 ||
                    (sampleRate in 44100..48000 && resolvedBitrateKbps > (sampleRate * 16 * 2 / 1000))
                ) -> 24
            isFlac -> 16
            else -> 16
        }

        val mimeType = when {
            isFlac -> "audio/flac"
            isMp3 -> "audio/mpeg"
            isAac -> "audio/mp4a-latm"
            else -> details.formatType?.let { "audio/$it" } ?: "audio/mpeg"
        }

        var bitrate = details.bitrate.takeIf { it != null && it > 0 } ?: 0
        if (bitrate <= 0 && (details.size ?: 0L) > 0L) {
            val durationSec = (_durationMs.value / 1000f).coerceAtLeast(1f)
            bitrate = (((details.size ?: 0L) * 8) / durationSec / 1000).toInt()
        }
        if (bitrate <= 0) {
            bitrate = when (details.level?.lowercase()) {
                "standard" -> 128
                "higher" -> 192
                "exhigh" -> 320
                "lossless" -> 960
                "hires", "jymaster", "jyeffect", "vivid", "sky" -> 1920
                "dolby" -> 768
                else -> 320
            }
        }

        _audioFormatInfo.value = Akari.NCM.player.core.AudioFormatInfo(
            bitrateKbps = bitrate,
            sampleRateHz = sampleRate,
            bitDepthBits = bitDepth,
            mimeType = mimeType,
            channels = 2,
            fileSizeBytes = details.size ?: 0L,
            qualityLevel = details.level
        )
    }

    private fun mergeLocalWithExoFormat(
        inspected: Akari.NCM.player.core.AudioFormatInfo,
        exoFormat: androidx.media3.common.Format?
    ): Akari.NCM.player.core.AudioFormatInfo {
        val sampleRate = inspected.sampleRateHz.takeIf { it > 0 }
            ?: exoFormat?.sampleRate?.takeIf { it > 0 }
            ?: 44100
        val channels = inspected.channels.takeIf { it > 0 }
            ?: exoFormat?.channelCount?.takeIf { it > 0 }
            ?: 2
        val mime = inspected.mimeType?.takeIf { it.isNotBlank() }
            ?: exoFormat?.sampleMimeType
            ?: exoFormat?.containerMimeType
        var bitrate = inspected.bitrateKbps.takeIf { it > 0 }
            ?: (exoFormat?.bitrate?.takeIf { it > 0 }?.div(1000) ?: 0)
        val fileSize = inspected.fileSizeBytes
        if (bitrate <= 0 && fileSize > 0L && _durationMs.value > 0L) {
            val durationSec = (_durationMs.value / 1000f).coerceAtLeast(1f)
            bitrate = ((fileSize * 8) / durationSec / 1000).toInt()
        }
        return Akari.NCM.player.core.AudioFormatInfo(
            bitrateKbps = bitrate,
            sampleRateHz = sampleRate,
            bitDepthBits = inspected.bitDepthBits.takeIf { it > 0 } ?: 16,
            mimeType = mime,
            channels = channels,
            fileSizeBytes = fileSize,
            qualityLevel = null
        )
    }

    private fun updateAudioFormatFromExo(format: androidx.media3.common.Format?) {
        val currentMedia = _currentMedia.value
        // 如果当前是在线曲目且已经有解析好的真实元数据，不再使用 ExoPlayer AudioTrack/AudioSink 渲染参数覆盖
        if (currentMedia is PlayableMedia.Online) {
            val details = resolvedDetailsCache[currentMedia.id]
            if (details != null) {
                applyAudioFormatFromResolvedDetails(details)
                return
            }
        }
        // 如果当前是本地曲目且已解析保存文件的真实头信息，优先保留文件真实位深/采样率/编码，避免播放器近似值误判
        if (currentMedia is PlayableMedia.LocalNcm) {
            val inspected = localFormatInfoCache[currentMedia.uri]
            if (inspected != null) {
                _audioFormatInfo.value = mergeLocalWithExoFormat(inspected, format)
                return
            }
        }
        if (format == null) return

        val sampleRate = format.sampleRate.takeIf { it > 0 } ?: 44100
        val channels = format.channelCount.takeIf { it > 0 } ?: 2
        val mime = format.sampleMimeType ?: format.containerMimeType
        val isLossy = mime?.contains("mpeg", ignoreCase = true) == true ||
            mime?.contains("mp4a", ignoreCase = true) == true ||
            mime?.contains("aac", ignoreCase = true) == true ||
            mime?.contains("ogg", ignoreCase = true) == true ||
            mime?.contains("opus", ignoreCase = true) == true
        val pcmEnc = format.pcmEncoding
        val bitDepth = when {
            isLossy -> 16
            pcmEnc == C.ENCODING_PCM_24BIT || pcmEnc == C.ENCODING_PCM_32BIT -> 24
            pcmEnc == C.ENCODING_PCM_16BIT -> 16
            else -> 16
        }
        var bitrate = if (format.bitrate > 0) format.bitrate / 1000 else 0
        var fileSize = 0L
        if (bitrate <= 0) {
            val durationSec = (_durationMs.value / 1000f).coerceAtLeast(1f)
            fileSize = currentMedia?.let { media ->
                if (media is PlayableMedia.LocalNcm) {
                    runCatching {
                        val uri = Uri.parse(media.uri)
                        if (uri.scheme == "content") {
                            context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
                        } else {
                            File(uri.path ?: "").length()
                        }
                    }.getOrDefault(0L)
                } else 0L
            } ?: 0L
            if (fileSize > 0) {
                bitrate = ((fileSize * 8) / durationSec / 1000).toInt()
            }
        }
        _audioFormatInfo.value = Akari.NCM.player.core.AudioFormatInfo(
            bitrateKbps = bitrate,
            sampleRateHz = sampleRate,
            bitDepthBits = bitDepth,
            mimeType = mime,
            channels = channels,
            fileSizeBytes = fileSize,
            qualityLevel = null
        )
    }

    /** Exposes the underlying ExoPlayer so [AmePlaybackService] can build a MediaSession around it. */
    val player: ExoPlayer get() = exoPlayer

    // --- PlayerController ---

    override fun load(media: PlayableMedia) {
        disableInfinitePlayback()
        ensureActive()
        interTrackWaitJob?.cancel()
        interTrackWaitJob = null
        isInterTrackWaiting = false
        _playlistSourceType.value = when (media) {
            is PlayableMedia.Online -> PlaylistSourceType.ONLINE
            is PlayableMedia.LocalNcm -> PlaylistSourceType.LOCAL
        }
        val mediaItem = buildMediaItem(media, includeLocalArtworkBytes = true)
        activeCacheKeyMap.remove(media.id)
        mediaMap[media.id] = media
        _playlist.value = listOf(media)
        _currentIndex.value = 0
        _currentMedia.value = media
        saveLastPlaybackState()
        prepareLoudnessSync(media)
        AppLogger.i("[AME_ONLINE_PLAY]", ">>> load single track '${media.title}' (id=${media.id})")
        exoPlayer.setMediaItem(mediaItem)
        refreshShuffledOrderIndices()
        exoPlayer.prepare()
        syncEffectiveDuration(exoPlayer, media)
        onTrackChanged(media)
        applyLoudnessNormalization(media)
        prefetchUpcomingTracksLoudness()
        listenTogetherManager.onLocalPlaybackAction("GOTO", 0L)
    }

    override fun loadPlaylist(
        items: List<PlayableMedia>,
        startIndex: Int,
        sourceType: PlaylistSourceType
    ) {
        _playlistSourceType.value = sourceType
        loadPlaylistInternal(items, startIndex, keepInfiniteMode = false)
    }

    private fun loadPlaylistInternal(
        items: List<PlayableMedia>,
        startIndex: Int,
        keepInfiniteMode: Boolean
    ) {
        if (!keepInfiniteMode) {
            disableInfinitePlayback()
        }
        ensureActive()
        ensurePlaybackServiceStarted()
        interTrackWaitJob?.cancel()
        interTrackWaitJob = null
        isInterTrackWaiting = false
        inflightUrlFetches.values.forEach { it.cancel() }
        inflightUrlFetches.clear()
        AppLogger.i("[AME_ONLINE_PLAY]", ">>> loadPlaylist size=${items.size}, startIndex=$startIndex, keepInfiniteMode=$keepInfiniteMode")
        mediaMap.clear()
        resolvedUrlCache.clear()
        resolvedDetailsCache.clear()
        activeCacheKeyMap.clear()
        probedDurationCache.clear()
        val safeStartIndex = if (items.isEmpty()) 0 else startIndex.coerceIn(0, items.size - 1)
        val mediaItems = items.mapIndexed { index, media ->
            mediaMap[media.id] = media
            buildMediaItem(media, includeLocalArtworkBytes = (index == safeStartIndex))
        }
        _playlist.value = items
        val startMedia = items.getOrNull(safeStartIndex)
        _currentMedia.value = sanitizeMediaForSource(startMedia, _playlistSourceType.value)
        _currentIndex.value = safeStartIndex
        saveLastPlaybackState()
        prepareLoudnessSync(startMedia)
        exoPlayer.setMediaItems(mediaItems, safeStartIndex, C.TIME_UNSET)
        if (exoPlayer.shuffleModeEnabled && !keepInfiniteMode && mediaItems.isNotEmpty()) {
            exoPlayer.setShuffleOrder(buildShuffleOrderStartingAt(mediaItems.size, safeStartIndex))
        }
        refreshShuffledOrderIndices()
        exoPlayer.prepare()
        syncEffectiveDuration(exoPlayer, startMedia)
        onTrackChanged(startMedia)
        applyLoudnessNormalization(startMedia)
        prefetchUpcomingTracksLoudness()
        listenTogetherManager.onLocalPlaybackAction("GOTO", 0L)
    }

    override fun disableInfinitePlayback() {
        infiniteStartJob?.cancel()
        infinitePrefetchJob?.cancel()
        _isFetchingRecommendations.value = false
        seenInfiniteTrackIds.clear()
        fallbackRecommendationPool.clear()
        if (_infinitePlayMode.value != InfinitePlayMode.None) {
            AppLogger.i("AME_INFINITE_PLAY", ">>> Exiting InfinitePlayMode (${_infinitePlayMode.value.label}), restoring fixed playback mode (repeat=$fixedRepeatMode, shuffle=$fixedShuffleEnabled)")
            _infinitePlayMode.value = InfinitePlayMode.None
            _repeatMode.value = fixedRepeatMode
            _shuffleEnabled.value = fixedShuffleEnabled
            runCatching {
                exoPlayer.repeatMode = when (fixedRepeatMode) {
                    RepeatMode.OFF -> Player.REPEAT_MODE_OFF
                    RepeatMode.ALL -> Player.REPEAT_MODE_ALL
                    RepeatMode.ONE -> Player.REPEAT_MODE_ONE
                }
                exoPlayer.shuffleModeEnabled = fixedShuffleEnabled
                refreshShuffledOrderIndices()
            }
        }
    }

    override fun startInfinitePlayback(mode: InfinitePlayMode, initialTracks: List<PlayableMedia>) {
        if (!mode.isActive) {
            disableInfinitePlayback()
            if (initialTracks.isNotEmpty()) {
                loadPlaylist(initialTracks, 0)
                play()
            }
            return
        }

        infiniteStartJob?.cancel()
        infinitePrefetchJob?.cancel()
        seenInfiniteTrackIds.clear()
        fallbackRecommendationPool.clear()
        if (!_infinitePlayMode.value.isActive) {
            fixedRepeatMode = _repeatMode.value
            fixedShuffleEnabled = _shuffleEnabled.value
        }
        _infinitePlayMode.value = mode
        _playlistSourceType.value = PlaylistSourceType.ONLINE
        // 强制设定无限歌单为顺序播放，且不改动固定歌单的播放模式配置
        _repeatMode.value = RepeatMode.OFF
        _shuffleEnabled.value = false
        ensureActive()
        exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
        exoPlayer.shuffleModeEnabled = false
        AppLogger.i("AME_INFINITE_PLAY", ">>> Starting InfinitePlayMode: ${mode.label}, forced sequential mode, initialTracks=${initialTracks.size}")

        // 若传入了已知的起始种子歌曲（例如单曲推荐卡片直接内嵌了歌曲元数据），立即加入新队列起播，随后后台预加载后续推荐
        if (initialTracks.isNotEmpty()) {
            val mappedInitial = initialTracks.map { media ->
                val resolved = if (media is PlayableMedia.Online) {
                    localTrackMatcher?.invoke(media) ?: media
                } else media
                seenInfiniteTrackIds.add(media.id)
                seenInfiniteTrackIds.add(resolved.id)
                resolved
            }
            loadPlaylistInternal(mappedInitial, startIndex = 0, keepInfiniteMode = true)
            play()
            checkAndPrefetchInfiniteQueue(autoAdvanceWhenAppended = false)
            return
        }

        infiniteStartJob = scope.launch {
            _isFetchingRecommendations.value = true
            try {
                val resolvedSeeds = withContext(Dispatchers.IO) {
                    fetchInitialSeedsForMode(mode)
                }
                if (resolvedSeeds.isNotEmpty() && _infinitePlayMode.value == mode) {
                    val mappedSeeds = resolvedSeeds.map { online ->
                        val resolved = localTrackMatcher?.invoke(online) ?: online
                        seenInfiniteTrackIds.add(online.id)
                        seenInfiniteTrackIds.add(resolved.id)
                        resolved
                    }
                    loadPlaylistInternal(mappedSeeds, startIndex = 0, keepInfiniteMode = true)
                    play()
                    checkAndPrefetchInfiniteQueue(autoAdvanceWhenAppended = false)
                } else {
                    AppLogger.w("AME_INFINITE_PLAY", ">>> No initial tracks resolved for mode=${mode.label}")
                    _error.value = "未能获取无限推荐起始曲目，请检查网络或登录状态"
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.e("AME_INFINITE_PLAY", ">>> Failed to startInfinitePlayback for mode=${mode.label}", e)
            } finally {
                _isFetchingRecommendations.value = false
            }
        }
    }

    private suspend fun fetchInitialSeedsForMode(mode: InfinitePlayMode): List<PlayableMedia.Online> {
        return when (mode) {
            is InfinitePlayMode.SongRadio -> {
                val seedDetails = if (mode.seedSongId.isNotBlank()) {
                    ncmApi.getSongDetails(listOf(mode.seedSongId))
                } else emptyList()

                if (seedDetails.isNotEmpty()) {
                    // 只将这一首特定种子歌曲加入初始播放队列，后续曲目通过预加载器无限续接
                    listOf(seedDetails.first())
                } else if (mode.fallbackPlaylistId != null && mode.fallbackPlaylistId > 0L) {
                    val radarTracks = ncmApi.getPlaylistTracks(mode.fallbackPlaylistId)
                    if (radarTracks.size > 1) {
                        synchronized(fallbackRecommendationPool) {
                            fallbackRecommendationPool.addAll(radarTracks.drop(1))
                        }
                    }
                    radarTracks.take(1)
                } else {
                    emptyList()
                }
            }
            is InfinitePlayMode.PersonalFm -> {
                val fmTracks = ncmApi.getPersonalFmSongs()
                if (fmTracks.isNotEmpty()) {
                    if (fmTracks.size > 1) {
                        synchronized(fallbackRecommendationPool) {
                            fallbackRecommendationPool.addAll(fmTracks.drop(1))
                        }
                    }
                    fmTracks.take(1)
                } else {
                    val dailyFallback = ncmApi.getDailyRecommendSongs()
                    if (dailyFallback.size > 1) {
                        synchronized(fallbackRecommendationPool) {
                            fallbackRecommendationPool.addAll(dailyFallback.drop(1))
                        }
                    }
                    dailyFallback.take(1)
                }
            }
            is InfinitePlayMode.Heartbeat -> {
                var targetPlaylistId = mode.playlistId
                if (targetPlaylistId <= 0L) {
                    val uid = sessionManager.getUserProfile()?.userId ?: 0L
                    targetPlaylistId = ncmApi.getUserPlaylists(uid).firstOrNull()?.id ?: 0L
                }
                val playlistTracks = if (targetPlaylistId > 0L) {
                    ncmApi.getPlaylistTracks(targetPlaylistId)
                } else emptyList()

                val seedSong = if (mode.seedSongId.isNotBlank()) {
                    playlistTracks.find { it.id == mode.seedSongId }
                        ?: ncmApi.getSongDetails(listOf(mode.seedSongId)).firstOrNull()
                } else {
                    playlistTracks.randomOrNull()
                }

                if (seedSong != null && targetPlaylistId > 0L) {
                    val intelTracks = ncmApi.getIntelligenceList(
                        playlistId = targetPlaylistId,
                        songId = seedSong.id,
                        startMusicId = seedSong.id
                    )
                    synchronized(fallbackRecommendationPool) {
                        fallbackRecommendationPool.addAll(intelTracks.filter { it.id != seedSong.id })
                        fallbackRecommendationPool.addAll(playlistTracks.filter { it.id != seedSong.id })
                    }
                    listOf(seedSong)
                } else if (seedSong != null) {
                    listOf(seedSong)
                } else {
                    val daily = ncmApi.getDailyRecommendSongs()
                    if (daily.size > 1) {
                        synchronized(fallbackRecommendationPool) {
                            fallbackRecommendationPool.addAll(daily.drop(1))
                        }
                    }
                    daily.take(1)
                }
            }
            InfinitePlayMode.None -> emptyList()
        }
    }

    /**
     * 检查当前无限播放队列剩余待播曲目数，当少于 2 首时静默预加载并追加推荐歌曲，保留已播历史。
     */
    internal fun checkAndPrefetchInfiniteQueue(autoAdvanceWhenAppended: Boolean = false) {
        val mode = _infinitePlayMode.value
        if (!mode.isActive) return

        val currentSize = _playlist.value.size
        val remaining = (currentSize - 1 - _currentIndex.value).coerceAtLeast(0)
        if (remaining >= 2 && !autoAdvanceWhenAppended) {
            return
        }
        if (infinitePrefetchJob?.isActive == true) {
            return
        }

        infinitePrefetchJob = scope.launch {
            _isFetchingRecommendations.value = true
            try {
                val nextBatch = withContext(Dispatchers.IO) {
                    fetchNextRecommendationBatch(mode, batchSize = 3)
                }
                if (nextBatch.isNotEmpty() && _infinitePlayMode.value == mode) {
                    val prevLastIndex = _playlist.value.lastIndex
                    val appendedCount = appendTracksToQueue(nextBatch)
                    if (autoAdvanceWhenAppended && appendedCount > 0) {
                        val nextIdx = (prevLastIndex + 1).coerceAtMost(_playlist.value.lastIndex)
                        skipToIndex(nextIdx)
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_INFINITE_PLAY", ">>> Prefetch recommendation batch failed: ${e.message}")
            } finally {
                _isFetchingRecommendations.value = false
            }
        }
    }

    private suspend fun fetchNextRecommendationBatch(
        mode: InfinitePlayMode,
        batchSize: Int = 3
    ): List<PlayableMedia> {
        val candidates = mutableListOf<PlayableMedia.Online>()

        when (mode) {
            is InfinitePlayMode.SongRadio -> {
                // 优先基于队列最后一首（或当前播放歌曲/初始种子歌曲）调用相似歌曲接口 (simiSong)
                val referenceSongId = (_playlist.value.lastOrNull() as? PlayableMedia.Online)?.id
                    ?: (_currentMedia.value as? PlayableMedia.Online)?.id
                    ?: mode.seedSongId

                val simiSongs = ncmApi.getSimiSongs(referenceSongId)
                    .filter { it.id !in seenInfiniteTrackIds }
                candidates.addAll(simiSongs.take(batchSize))

                // 若当前末尾歌曲的相似歌曲已被耗尽，尝试基于初始种子歌曲请求相似推荐
                if (candidates.isEmpty() && referenceSongId != mode.seedSongId && mode.seedSongId.isNotBlank()) {
                    val seedSimi = ncmApi.getSimiSongs(mode.seedSongId)
                        .filter { it.id !in seenInfiniteTrackIds }
                    candidates.addAll(seedSimi.take(batchSize))
                }

                // 若相似歌曲接口无返回（例如未登录或冷门单曲），在种子雷达歌单下从原雷达歌单池中补充
                if (candidates.isEmpty() && mode.fallbackPlaylistId != null && mode.fallbackPlaylistId > 0L) {
                    val needLoadRadar = synchronized(fallbackRecommendationPool) {
                        fallbackRecommendationPool.none { it.id !in seenInfiniteTrackIds }
                    }
                    if (needLoadRadar) {
                        val radarTracks = ncmApi.getPlaylistTracks(mode.fallbackPlaylistId)
                        synchronized(fallbackRecommendationPool) {
                            fallbackRecommendationPool.addAll(radarTracks)
                        }
                    }
                    synchronized(fallbackRecommendationPool) {
                        val fromPool = fallbackRecommendationPool.filter { it.id !in seenInfiniteTrackIds }.take(batchSize)
                        candidates.addAll(fromPool)
                    }
                }

                // 最终兜底：私人 FM 或每日推荐
                if (candidates.isEmpty()) {
                    val fmFallback = ncmApi.getPersonalFmSongs().filter { it.id !in seenInfiniteTrackIds }
                    candidates.addAll(fmFallback.take(batchSize))
                }
            }
            is InfinitePlayMode.PersonalFm -> {
                synchronized(fallbackRecommendationPool) {
                    val buffered = fallbackRecommendationPool.filter { it.id !in seenInfiniteTrackIds }.take(batchSize)
                    candidates.addAll(buffered)
                    fallbackRecommendationPool.removeAll(buffered.toSet())
                }
                if (candidates.size < batchSize) {
                    val fmSongs = ncmApi.getPersonalFmSongs().filter { it.id !in seenInfiniteTrackIds }
                    candidates.addAll(fmSongs.take(batchSize - candidates.size))
                    if (fmSongs.size > batchSize) {
                        synchronized(fallbackRecommendationPool) {
                            fallbackRecommendationPool.addAll(fmSongs.drop(batchSize))
                        }
                    }
                }
            }
            is InfinitePlayMode.Heartbeat -> {
                synchronized(fallbackRecommendationPool) {
                    val buffered = fallbackRecommendationPool.filter { it.id !in seenInfiniteTrackIds }.take(batchSize)
                    candidates.addAll(buffered)
                    fallbackRecommendationPool.removeAll(buffered.toSet())
                }
                if (candidates.isEmpty()) {
                    val referenceSongId = (_playlist.value.lastOrNull() as? PlayableMedia.Online)?.id
                        ?: mode.seedSongId
                    if (mode.playlistId > 0L && referenceSongId.isNotBlank()) {
                        val intelList = ncmApi.getIntelligenceList(
                            playlistId = mode.playlistId,
                            songId = referenceSongId,
                            startMusicId = referenceSongId
                        ).filter { it.id !in seenInfiniteTrackIds }
                        candidates.addAll(intelList.take(batchSize))
                        if (intelList.size > batchSize) {
                            synchronized(fallbackRecommendationPool) {
                                fallbackRecommendationPool.addAll(intelList.drop(batchSize))
                            }
                        }
                    }
                    if (candidates.isEmpty() && referenceSongId.isNotBlank()) {
                        val simiFallback = ncmApi.getSimiSongs(referenceSongId).filter { it.id !in seenInfiniteTrackIds }
                        candidates.addAll(simiFallback.take(batchSize))
                    }
                }
            }
            InfinitePlayMode.None -> Unit
        }

        return candidates.distinctBy { it.id }.map { online ->
            localTrackMatcher?.invoke(online) ?: online
        }
    }

    /**
     * 将推荐曲目无缝追加至当前播放队列尾部，不打断当前播放且完整保留已播历史。
     */
    internal fun appendTracksToQueue(newTracks: List<PlayableMedia>): Int {
        if (newTracks.isEmpty()) return 0
        ensureActive()
        val currentList = _playlist.value.toMutableList()
        val existingIds = currentList.map { it.id }.toHashSet()
        val uniqueToAdd = newTracks.filter { track ->
            track.id !in existingIds && seenInfiniteTrackIds.add(track.id)
        }
        if (uniqueToAdd.isEmpty()) return 0

        val mediaItemsToAdd = uniqueToAdd.map { media ->
            mediaMap[media.id] = media
            buildMediaItem(media)
        }
        currentList.addAll(uniqueToAdd)
        _playlist.value = currentList
        exoPlayer.addMediaItems(mediaItemsToAdd)
        refreshShuffledOrderIndices()
        prefetchUpcomingTracksLoudness()
        AppLogger.i(
            "AME_INFINITE_PLAY",
            ">>> Appended ${uniqueToAdd.size} recommended tracks to queue (total=${currentList.size}): ${uniqueToAdd.joinToString { it.title }}"
        )
        return uniqueToAdd.size
    }

    internal val isFadingOutActive: Boolean
        get() = isFadingOut

    internal val isInterTrackWaitingActive: Boolean
        get() = isInterTrackWaiting

    private fun startFadeIn() {
        fadeJob?.cancel()
        val wasFadingOut = isFadingOut
        isFadingOut = false
        val startMult = if (exoPlayer.isPlaying) currentFadeMultiplier else 0f
        applyEffectiveVolume(startMult)
        exoPlayer.play()
        if (wasFadingOut || exoPlayer.isPlaying) {
            _isPlaying.value = true
            syncIslandState()
        }
        val duration = (ThemePrefs.playbackFadeDurationMs * (1.0f - startMult)).toLong().coerceIn(50L, 2000L)
        val stepInterval = 20L
        val steps = (duration / stepInterval).coerceAtLeast(1)
        fadeJob = scope.launch {
            for (i in 1..steps) {
                delay(stepInterval)
                val t = i.toFloat() / steps
                val factor = kotlin.math.sin(t * kotlin.math.PI / 2.0).toFloat()
                val mult = startMult + (1.0f - startMult) * factor
                applyEffectiveVolume(mult)
            }
            applyEffectiveVolume(1.0f)
        }
    }

    internal fun startFadeOut(onComplete: () -> Unit) {
        fadeJob?.cancel()
        isFadingOut = true
        // 立即将 UI 播放状态切换为暂停，避免在音频淡出期间播放按钮延迟转变状态
        _isPlaying.value = false
        syncIslandState()
        val startMult = currentFadeMultiplier
        val duration = (ThemePrefs.playbackFadeDurationMs * startMult).toLong().coerceIn(50L, 2000L)
        val stepInterval = 20L
        val steps = (duration / stepInterval).coerceAtLeast(1)
        fadeJob = scope.launch {
            for (i in 1..steps) {
                delay(stepInterval)
                val t = i.toFloat() / steps
                val factor = kotlin.math.cos(t * kotlin.math.PI / 2.0).toFloat()
                val mult = startMult * factor
                applyEffectiveVolume(mult)
            }
            applyEffectiveVolume(0f)
            onComplete()
            isFadingOut = false
            applyEffectiveVolume(1.0f)
        }
    }

    override fun play() {
        ensureActive()
        ensurePlaybackServiceStarted(requireForeground = true)
        if (interTrackWaitJob?.isActive == true) {
            interTrackWaitJob?.cancel()
            interTrackWaitJob = null
            isInterTrackWaiting = false
            _loudnessState.value = _loudnessState.value.copy(isInterTrackWaiting = false)
            prepareLoudnessSync(_currentMedia.value)
        }
        if (exoPlayer.playbackState == Player.STATE_IDLE && exoPlayer.mediaItemCount > 0) {
            exoPlayer.prepare()
            applyLoudnessNormalization(_currentMedia.value)
            prefetchUpcomingTracksLoudness()
        }
        AppLogger.i("[AME_ONLINE_PLAY]", ">>> play() called (fadeEnabled=${ThemePrefs.playbackFadeEnabled})")
        if (!ThemePrefs.playbackFadeEnabled) {
            fadeJob?.cancel()
            val wasFadingOut = isFadingOut
            isFadingOut = false
            applyEffectiveVolume(1.0f)
            exoPlayer.play()
            if (wasFadingOut || exoPlayer.isPlaying) {
                _isPlaying.value = true
                syncIslandState()
            }
            listenTogetherManager.onLocalPlaybackAction("PLAY")
            return
        }
        startFadeIn()
        listenTogetherManager.onLocalPlaybackAction("PLAY")
    }

    override fun pause() {
        pause(immediate = false)
    }

    fun pause(immediate: Boolean = false) {
        ensureActive()
        interTrackWaitJob?.cancel()
        interTrackWaitJob = null
        if (isInterTrackWaiting) {
            isInterTrackWaiting = false
            _loudnessState.value = _loudnessState.value.copy(isInterTrackWaiting = false)
        }
        AppLogger.i("[AME_ONLINE_PLAY]", ">>> pause(immediate=$immediate) called (fadeEnabled=${ThemePrefs.playbackFadeEnabled}, isFadingOut=$isFadingOut)")
        if (immediate || !ThemePrefs.playbackFadeEnabled || (!exoPlayer.isPlaying && !isFadingOut)) {
            fadeJob?.cancel()
            isFadingOut = false
            _isPlaying.value = false
            exoPlayer.pause()
            applyEffectiveVolume(1.0f)
            syncIslandState()
            listenTogetherManager.onLocalPlaybackAction("PAUSE")
            return
        }
        if (isFadingOut) {
            _isPlaying.value = false
            return
        }
        startFadeOut {
            exoPlayer.pause()
        }
        listenTogetherManager.onLocalPlaybackAction("PAUSE")
    }

    override fun togglePlayPause() {
        ensureActive()
        if (isFadingOut || !exoPlayer.isPlaying) {
            play()
        } else {
            pause()
        }
    }

    override fun switchCurrentTrackQuality(quality: QualityLevel) {
        ensureActive()
        // 同步更新当前网络环境的默认播放音质（不影响默认下载音质）
        sessionManager.saveActivePlaybackQualityLevel(quality)
        val effectiveTarget = sessionManager.getEffectiveQualityLevel()

        resolvedUrlCache.clear()
        resolvedDetailsCache.clear()

        val current = _currentMedia.value ?: return
        val onlineMedia: PlayableMedia.Online = when (current) {
            is PlayableMedia.Online -> current
            is PlayableMedia.LocalNcm -> {
                val validSongId = AudioQualityClassifier.extractValidNcmSongId(
                    media = current,
                    playlistSourceType = _playlistSourceType.value
                )
                if (validSongId != null) {
                    PlayableMedia.Online(
                        id = validSongId,
                        title = current.title,
                        artist = current.artist,
                        album = current.album,
                        coverUrl = current.coverUrl,
                        durationMs = current.durationMs
                    )
                } else {
                    return
                }
            }
        }

        qualitySwitchJob?.cancel()
        inflightUrlFetches.remove(onlineMedia.id)?.cancel()

        qualitySwitchJob = scope.launch {
            AppLogger.i(
                "[AME_ONLINE_PLAY]",
                ">>> switchCurrentTrackQuality: requesting '${onlineMedia.title}' (id=${onlineMedia.id}) at quality=${effectiveTarget.value}"
            )
            val details = withContext(Dispatchers.IO) {
                ncmApi.getSongUrlDetails(onlineMedia, quality = effectiveTarget)
            }
            if (details == null) {
                AppLogger.w("[AME_ONLINE_PLAY]", ">>> switchCurrentTrackQuality failed: unable to resolve URL for ${onlineMedia.id}")
                _error.value = "切换音质失败，未能获取该音质播放链接"
                return@launch
            }
            if (_currentMedia.value?.id != onlineMedia.id) {
                return@launch
            }

            // 清除旧缓存条目，确保 ExoPlayer 重新拉取新请求的音质音频流
            val previousCacheKey = activeCacheKeyMap.remove(onlineMedia.id)
            if (isAudioCacheInitialized) {
                val keysToEvict = setOfNotNull(
                    previousCacheKey,
                    "${onlineMedia.id}#${effectiveTarget.value}",
                    details.level?.takeIf { it.isNotBlank() }?.let { "${onlineMedia.id}#$it" }
                )
                withContext(Dispatchers.IO) {
                    keysToEvict.forEach { key ->
                        runCatching { audioCache.removeResource(key) }
                    }
                }
            }

            if (_currentMedia.value?.id != onlineMedia.id) {
                return@launch
            }

            mediaMap[onlineMedia.id] = onlineMedia
            resolvedUrlCache[onlineMedia.id] = details.url
            resolvedDetailsCache[onlineMedia.id] = details

            if (_currentMedia.value !is PlayableMedia.Online) {
                _currentMedia.value = onlineMedia
                val curIdx = _currentIndex.value
                val updatedList = _playlist.value.toMutableList()
                if (curIdx in updatedList.indices && updatedList[curIdx].id == onlineMedia.id) {
                    updatedList[curIdx] = onlineMedia
                    _playlist.value = updatedList
                }
            }

            loudnessManager.registerOnlineLoudness(
                songId = onlineMedia.id,
                gainDb = details.gain,
                peak = details.peak,
                vdDb = details.vdDb,
                isFreeTrial = details.isFreeTrial,
                qualityLevel = details.level.orEmpty(),
                fileSignature = details.fileSignature
            )
            applyAudioFormatFromResolvedDetails(details)
            syncEffectiveDuration(exoPlayer, onlineMedia)
            applyLoudnessNormalization(onlineMedia)

            val idx = exoPlayer.currentMediaItemIndex
            if (idx != C.INDEX_UNSET && idx in 0 until exoPlayer.mediaItemCount) {
                val livePositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                val shouldResume = _isPlaying.value || (exoPlayer.playWhenReady && !isFadingOut)
                val updatedItem = buildMediaItem(
                    media = onlineMedia,
                    reloadToken = "${details.level ?: effectiveTarget.value}_${System.currentTimeMillis()}"
                )
                exoPlayer.replaceMediaItem(idx, updatedItem)
                exoPlayer.seekTo(idx, livePositionMs)
                exoPlayer.prepare()
                if (shouldResume) {
                    exoPlayer.play()
                }
            }
        }
    }

    override fun seekTo(positionMs: Long) {
        ensureActive()
        val clampedPos = PlaybackSeekSupport.clampSeekTargetMs(
            requestedMs = positionMs,
            playerDurationMs = exoPlayer.duration,
            effectiveDurationMs = _durationMs.value
        )
        if (exoPlayer.playbackState == Player.STATE_READY &&
            !exoPlayer.isCurrentMediaItemSeekable &&
            clampedPos > 0L
        ) {
            AppLogger.w("[AME_ONLINE_PLAY]", ">>> Ignoring seekTo($clampedPos): current media item is unseekable")
            return
        }
        lastUserSeekRealtimeMs = SystemClock.elapsedRealtime()
        exoPlayer.seekTo(clampedPos)
        _currentPositionMs.value = clampedPos
        updateCurrentLyricForPosition(clampedPos)
        syncIslandState()
        listenTogetherManager.onLocalPlaybackAction("SEEK", clampedPos)
    }

    override fun skipToNext() {
        ensureActive()
        if (exoPlayer.hasNextMediaItem()) {
            transitionToTrackWithGap { exoPlayer.seekToNextMediaItem() }
            if (_infinitePlayMode.value.isActive) {
                checkAndPrefetchInfiniteQueue(autoAdvanceWhenAppended = false)
            }
        } else if (_infinitePlayMode.value.isActive) {
            // 在无限播放模式下处于队尾时点击下一首，立即触发拉取并在追加后自动切到新曲目
            AppLogger.i("AME_INFINITE_PLAY", ">>> skipToNext at end of infinite queue, triggering immediate fetch & advance")
            checkAndPrefetchInfiniteQueue(autoAdvanceWhenAppended = true)
        } else if (exoPlayer.mediaItemCount > 0) {
            val timeline = exoPlayer.currentTimeline
            val firstIdx = if (!timeline.isEmpty) {
                timeline.getFirstWindowIndex(exoPlayer.shuffleModeEnabled)
                    .takeIf { it != C.INDEX_UNSET } ?: 0
            } else {
                0
            }
            transitionToTrackWithGap { exoPlayer.seekToDefaultPosition(firstIdx) }
        }
    }

    override fun skipToPrevious() {
        ensureActive()
        if (exoPlayer.hasPreviousMediaItem()) {
            // 直接使用 seekToPreviousMediaItem() 切至上一曲，避免 ExoPlayer seekToPrevious()
            // 在播放进度超过 3 秒时先回退至当前曲目开头的问题
            transitionToTrackWithGap { exoPlayer.seekToPreviousMediaItem() }
        } else if (exoPlayer.mediaItemCount > 0) {
            val timeline = exoPlayer.currentTimeline
            val lastIdx = if (!timeline.isEmpty) {
                timeline.getLastWindowIndex(exoPlayer.shuffleModeEnabled)
                    .takeIf { it != C.INDEX_UNSET }
                    ?: (exoPlayer.mediaItemCount - 1).coerceAtLeast(0)
            } else {
                (exoPlayer.mediaItemCount - 1).coerceAtLeast(0)
            }
            transitionToTrackWithGap { exoPlayer.seekToDefaultPosition(lastIdx) }
        }
    }

    override fun skipToIndex(index: Int) {
        ensureActive()
        transitionToTrackWithGap { exoPlayer.seekToDefaultPosition(index) }
        if (_infinitePlayMode.value.isActive) {
            checkAndPrefetchInfiniteQueue(autoAdvanceWhenAppended = false)
        }
    }

    override fun skipToIndexAndReshuffle(index: Int) {
        ensureActive()
        val size = _playlist.value.size
        if (exoPlayer.shuffleModeEnabled &&
            !_infinitePlayMode.value.isActive &&
            index in 0 until size &&
            index != _currentIndex.value
        ) {
            exoPlayer.setShuffleOrder(buildShuffleOrderStartingAt(size, index))
            refreshShuffledOrderIndices()
        }
        skipToIndex(index)
        prefetchUpcomingTracksLoudness()
    }

    override fun insertAsNext(media: PlayableMedia) {
        ensureActive()
        val currentList = _playlist.value.toMutableList()
        val mediaItem = buildMediaItem(media)
        mediaMap[media.id] = media

        if (currentList.isEmpty()) {
            loadPlaylist(listOf(media), 0)
            return
        }

        val curIdx = _currentIndex.value.coerceIn(0, currentList.lastIndex)
        if (currentList[curIdx].id == media.id) {
            AppLogger.i("[AME_ONLINE_PLAY]", ">>> '${media.title}' is already currently playing; skip insertAsNext")
            return
        }

        val existingIndex = currentList.indexOfFirst { it.id == media.id }

        if (exoPlayer.shuffleModeEnabled) {
            val currentOrder = computeShuffledOrderIndices(exoPlayer.currentTimeline)
                .takeIf { it.size == currentList.size }
                ?: _shuffledOrderIndices.value.takeIf { it.size == currentList.size }
                ?: (0 until currentList.size).toList()

            val targetPlaylistIndex = if (existingIndex >= 0) {
                currentList[existingIndex] = media
                _playlist.value = currentList
                existingIndex
            } else {
                val appendIndex = currentList.size
                currentList.add(media)
                _playlist.value = currentList
                exoPlayer.addMediaItem(mediaItem)
                appendIndex
            }

            val newOrder = computeShuffledOrderForInsertNext(
                currentOrder = currentOrder,
                currentPlaylistIndex = curIdx,
                targetPlaylistIndex = targetPlaylistIndex
            )
            exoPlayer.setShuffleOrder(
                ShuffleOrder.DefaultShuffleOrder(newOrder, kotlin.random.Random.nextLong())
            )
            _shuffledOrderIndices.value = newOrder.toList()
            refreshShuffledOrderIndices()
            prefetchUpcomingTracksLoudness()
            AppLogger.i(
                "[AME_ONLINE_PLAY]",
                ">>> Positioned '${media.title}' as next track in shuffle queue (playlistIndex=$targetPlaylistIndex, movedExisting=${existingIndex >= 0})"
            )
            return
        }

        when (val plan = computeSequentialInsertNextPlan(currentList.map { it.id }, curIdx, media.id)) {
            SequentialInsertNextPlan.AlreadyCurrent -> return
            is SequentialInsertNextPlan.MoveExisting -> {
                if (plan.fromIndex != plan.toIndex) {
                    currentList.removeAt(plan.fromIndex)
                    currentList.add(plan.toIndex, media)
                    _playlist.value = currentList
                    _currentIndex.value = plan.newCurrentIndex
                    exoPlayer.moveMediaItem(plan.fromIndex, plan.toIndex)
                } else {
                    currentList[plan.toIndex] = media
                    _playlist.value = currentList
                }
                refreshShuffledOrderIndices()
                prefetchUpcomingTracksLoudness()
                AppLogger.i(
                    "[AME_ONLINE_PLAY]",
                    ">>> Moved existing '${media.title}' from ${plan.fromIndex} to next index ${plan.toIndex}"
                )
            }
            is SequentialInsertNextPlan.InsertNew -> {
                currentList.add(plan.insertIndex, media)
                _playlist.value = currentList
                exoPlayer.addMediaItem(plan.insertIndex, mediaItem)
                refreshShuffledOrderIndices()
                prefetchUpcomingTracksLoudness()
                AppLogger.i(
                    "[AME_ONLINE_PLAY]",
                    ">>> Inserted '${media.title}' as next track at index ${plan.insertIndex}"
                )
            }
        }
    }

    override fun setRepeatMode(mode: RepeatMode) {
        ensureActive()
        if (_infinitePlayMode.value.isActive) {
            // 无限歌单强制固定为顺序播放，与固定歌单独立
            exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
            _repeatMode.value = RepeatMode.OFF
            return
        }
        exoPlayer.repeatMode = when (mode) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }
        fixedRepeatMode = mode
        _repeatMode.value = mode
        ThemePrefs.playbackRepeatMode = mode.name
        prefetchUpcomingTracksLoudness()
    }

    override fun toggleShuffle() {
        ensureActive()
        if (_infinitePlayMode.value.isActive) {
            // 无限歌单强制固定为顺序播放，与固定歌单独立
            exoPlayer.shuffleModeEnabled = false
            _shuffleEnabled.value = false
            refreshShuffledOrderIndices()
            return
        }
        val next = !exoPlayer.shuffleModeEnabled
        exoPlayer.shuffleModeEnabled = next
        if (next && _playlist.value.isNotEmpty()) {
            exoPlayer.setShuffleOrder(buildShuffleOrderStartingAt(_playlist.value.size, _currentIndex.value))
        }
        fixedShuffleEnabled = next
        _shuffleEnabled.value = next
        ThemePrefs.playbackShuffleEnabled = next
        refreshShuffledOrderIndices()
        prefetchUpcomingTracksLoudness()
    }

    override fun setVolume(volume: Float) {
        ensureActive()
        _volume.value = volume.coerceIn(0f, 1f)
        applyEffectiveVolume()
    }

    override fun setVolumeNormalizationEnabled(enabled: Boolean) {
        ThemePrefs.volumeNormalizationEnabled = enabled
        applyLoudnessNormalization()
    }

    override fun setTargetLoudness(targetLufs: Float) {
        ThemePrefs.targetLoudnessLufs = targetLufs
        applyLoudnessNormalization()
    }

    override fun requestUsbPermission() {
        usbAudioManager.requestUsbPermissionForCurrentDevice()
    }

    override fun setUsbExclusiveMode(enabled: Boolean) {
        ensureActive()
        if (enabled) {
            syncVolumeFromSystem()
        }
        usbAudioManager.setExclusiveModeEnabled(enabled)
        val currentDevice = usbAudioManager.connectedUsbDevice.value
        val hasPermission = usbAudioManager.usbDeviceDetails.value?.hasPermission == true
        applyUsbAudioRouting(currentDevice, enabled, hasPermission)

        if (!enabled) {
            applyEffectiveVolume()
            if (_isPlaying.value) {
                // Switching OFF exclusive: re-sync ExoPlayer to flush and resume system AudioTrack cleanly
                val currentPos = exoPlayer.currentPosition
                exoPlayer.seekTo(currentPos)
            }
        }
    }

    private fun applyUsbAudioRouting(
        device: AudioDeviceInfo?,
        isExclusive: Boolean,
        hasPermission: Boolean = usbAudioManager.usbDeviceDetails.value?.hasPermission == true
    ) {
        val enableBitPerfect = isExclusive && device != null && hasPermission
        usbAudioSink?.setBitPerfectEnabled(enableBitPerfect)
        // USB DAC 独占 / Bit-Perfect 生效时强制旁路所有响度均衡与限幅 DSP，确保纯源码直通
        loudnessAudioProcessor.usbExclusiveBypass = enableBitPerfect
        applyLoudnessNormalization()
        if (enableBitPerfect && device != null) {
            val uac = usbAudioManager.uacVersion.value ?: "UAC"
            AppLogger.i("[AME_USB_AUDIO]", ">>> Applying USB Exclusive Routing to device: '${device.productName}' ($uac, id=${device.id}, type=${device.type}, hasPerm=$hasPermission)")
            // 禁止 DefaultAudioSink 将硬件路径抢占至 USB DAC：独占通道由 UsbAudioSink 通过 usbdevfs 接管
            exoPlayer.setPreferredAudioDevice(null)
            val audioAttributes = androidx.media3.common.AudioAttributes.Builder()
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .setUsage(C.USAGE_MEDIA)
                .setAllowedCapturePolicy(C.ALLOW_CAPTURE_BY_NONE)
                .build()
            exoPlayer.setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            usbAudioSink?.onUsbPermissionGranted()
            applyEffectiveVolume()
        } else {
            if (isExclusive && device != null && !hasPermission) {
                AppLogger.i("[AME_USB_AUDIO]", ">>> USB Exclusive switch ON for '${device.productName}', awaiting hardware USB permission before enabling bit-perfect routing")
            } else {
                AppLogger.i("[AME_USB_AUDIO]", ">>> Reverting USB Audio routing to default (isExclusive=$isExclusive, device=${device?.productName})")
            }
            exoPlayer.setAudioAttributes(defaultMusicAudioAttributes, /* handleAudioFocus = */ true)
            if (device != null) {
                AppLogger.i("[AME_USB_AUDIO]", ">>> Routing standard AudioTrack to USB device: '${device.productName}'")
                exoPlayer.setPreferredAudioDevice(device)
            } else {
                exoPlayer.setPreferredAudioDevice(null)
            }
            applyEffectiveVolume()
            if (isExclusive && device == null && _isPlaying.value) {
                AppLogger.w("[AME_USB_AUDIO]", ">>> USB Audio DAC unplugged during exclusive playback! Pausing audio to protect ears/speakers.")
                pause(immediate = true)
            }
        }
    }

    // ── Parametric EQ & OPRA Headphone Matching ──

    private fun restoreEqStateFromPrefs() {
        val mode = EqPrefs.getEqMode()
        val storedA = if (mode != EqMode.MANUAL) EqPrefs.getActiveOpraHeadphoneA() else null
        val storedB = if (mode == EqMode.HEADPHONE_MATCH) EqPrefs.getActiveOpraHeadphoneB() else null
        if (mode == EqMode.MANUAL) {
            EqPrefs.clearActiveOpraCache()
        }
        val initialOutput = usbAudioManager.activeOutputDevice.value
        _eqState.value = EqState(
            isEnabled = EqPrefs.getEqEnabled(),
            mode = mode,
            manualEqStyle = EqPrefs.getManualEqStyle(),
            manualBands = EqPrefs.getManualBands(),
            graphicEqGainsDb = EqPrefs.getGraphicEqGainsDb(),
            autoPreampEnabled = EqPrefs.getAutoPreampEnabled(),
            preampOffsetDb = EqPrefs.getPreampOffsetDb(),
            manualPreampDb = EqPrefs.getManualPreampDb(),
            selectedHeadphoneA = storedA,
            selectedHeadphoneB = storedB,
            userPresets = EqPrefs.getUserPresets(),
            rememberPerOutputDevice = EqPrefs.getRememberPerOutputDevice(),
            activeOutputDeviceKey = initialOutput.key,
            activeOutputDeviceName = initialOutput.displayName,
            activeOutputDeviceType = initialOutput.type,
            savedDeviceProfileCount = EqPrefs.getDeviceProfilesMap().size,
            preferUsbHardwareVolume = EqPrefs.getPreferUsbHardwareVolume(),
            catalogSource = EqPrefs.getCatalogSource(),
            squigTargetCurve = EqPrefs.getSquigTargetCurve()
        )
    }

    private fun currentEqSampleRate(): Double {
        val sr = exoPlayer.audioFormat?.sampleRate ?: _audioFormatInfo.value.sampleRateHz
        return if (sr > 0) sr.toDouble() else 48000.0
    }

    private fun computeEqOutputRouteStatus(eqActive: Boolean): EqOutputRouteStatus {
        val usbExclusiveActive = usbAudioManager.isExclusiveModeEnabled.value &&
            (usbAudioSink?.isExclusiveStreamActive() == true || isUsbBitPerfectActive())
        val hwVolActive = usbAudioSink?.isHardwareVolumeActive() == true
        return when {
            usbExclusiveActive && eqActive -> EqOutputRouteStatus.USB_EXCLUSIVE_DSP_EQ
            usbExclusiveActive && !eqActive && (hwVolActive || lastExclusiveEffectiveVol >= 0.9999f) ->
                EqOutputRouteStatus.BIT_PERFECT_DIRECT
            usbExclusiveActive && !eqActive -> EqOutputRouteStatus.USB_EXCLUSIVE_SW_VOLUME
            !usbExclusiveActive && eqActive -> EqOutputRouteStatus.SYSTEM_DSP_EQ
            else -> EqOutputRouteStatus.SYSTEM_BYPASS
        }
    }

    private fun updateEqOutputRouteStatus() {
        val current = _eqState.value
        val hwVolActive = usbAudioSink?.isHardwareVolumeActive() == true
        val route = computeEqOutputRouteStatus(current.isActive)
        if (current.outputRouteStatus != route || current.isUsbHardwareVolumeActive != hwVolActive) {
            _eqState.value = current.copy(
                outputRouteStatus = route,
                isUsbHardwareVolumeActive = hwVolActive
            )
        }
    }

    private fun persistGlobalEqPrefs(state: EqState) {
        EqPrefs.setEqEnabled(state.isEnabled)
        EqPrefs.setEqMode(state.mode)
        EqPrefs.setManualEqStyle(state.manualEqStyle)
        EqPrefs.setManualBands(state.manualBands)
        EqPrefs.setGraphicEqGainsDb(state.graphicEqGainsDb)
        EqPrefs.setAutoPreampEnabled(state.autoPreampEnabled)
        EqPrefs.setPreampOffsetDb(state.preampOffsetDb)
        EqPrefs.setManualPreampDb(state.manualPreampDb)
        EqPrefs.setUserPresets(state.userPresets)
        EqPrefs.setRememberPerOutputDevice(state.rememberPerOutputDevice)
        EqPrefs.setPreferUsbHardwareVolume(state.preferUsbHardwareVolume)
        EqPrefs.setCatalogSource(state.catalogSource)
        EqPrefs.setSquigTargetCurve(state.squigTargetCurve)

        if (state.mode == EqMode.MANUAL) {
            EqPrefs.clearActiveOpraCache()
        } else {
            EqPrefs.setActiveOpraHeadphoneA(state.selectedHeadphoneA)
            EqPrefs.setActiveOpraHeadphoneB(
                if (state.mode == EqMode.HEADPHONE_MATCH) state.selectedHeadphoneB else null
            )
        }
    }

    private fun recomputeAndApplyEq(persistActiveProfile: Boolean = true) {
        val current = _eqState.value
        val sampleRate = currentEqSampleRate()

        val effectiveBands: List<EqBand>
        val matchCompatibility: Akari.NCM.player.core.eq.MatchCompatibility?
        val matchWarnings: List<String>

        when (current.mode) {
            EqMode.MANUAL -> {
                effectiveBands = when (current.manualEqStyle) {
                    ManualEqStyle.GRAPHIC -> GraphicEqDefaults.toEqBands(current.graphicEqGainsDb)
                    ManualEqStyle.PARAMETRIC -> current.manualBands
                }
                matchCompatibility = null
                matchWarnings = emptyList()
            }
            EqMode.HEADPHONE_CORRECTION -> {
                val a = current.selectedHeadphoneA
                if (a != null) {
                    val result = HeadphoneMatchEngine.buildCorrection(a, sampleRate)
                    effectiveBands = result.bands
                    matchCompatibility = result.compatibility
                    matchWarnings = result.warnings
                } else {
                    effectiveBands = emptyList()
                    matchCompatibility = null
                    matchWarnings = emptyList()
                }
            }
            EqMode.HEADPHONE_MATCH -> {
                val a = current.selectedHeadphoneA
                val b = current.selectedHeadphoneB
                if (a != null && b != null) {
                    val result = HeadphoneMatchEngine.buildMatch(a, b, sampleRate)
                    effectiveBands = result.bands
                    matchCompatibility = result.compatibility
                    matchWarnings = result.warnings
                } else {
                    effectiveBands = emptyList()
                    matchCompatibility = null
                    matchWarnings = emptyList()
                }
            }
        }

        val analysis = EqResponseCalculator.analyzePreamp(effectiveBands, sampleRate)
        val effectivePreampDb = EqResponseCalculator.resolveEffectivePreampDb(
            autoPreampEnabled = current.autoPreampEnabled,
            autoPreampDb = analysis.autoPreampDb,
            preampOffsetDb = current.preampOffsetDb,
            manualPreampDb = current.manualPreampDb
        )

        val updatedPre = current.copy(
            activeBands = effectiveBands,
            autoPreampDb = analysis.autoPreampDb,
            effectivePreampDb = effectivePreampDb,
            peakGainDb = analysis.peakGainDb,
            hasHighBoostWarning = analysis.hasHighBoostWarning,
            matchCompatibility = matchCompatibility,
            matchWarnings = matchWarnings
        )
        val isEqActive = updatedPre.isActive
        val route = computeEqOutputRouteStatus(isEqActive)
        val hwVolActive = usbAudioSink?.isHardwareVolumeActive() == true

        // Dual-path sync: Media3 processor + native global store (USB exclusive pipeline)
        if (isEqActive) {
            parametricEqAudioProcessor.apply(effectiveBands, effectivePreampDb)
            NativeEqBridge.pushGlobalConfig(
                enabled = true,
                preampDb = effectivePreampDb,
                bands = effectiveBands
            )
        } else {
            parametricEqAudioProcessor.bypass()
            NativeEqBridge.pushGlobalConfig(
                enabled = false,
                preampDb = 0.0,
                bands = emptyList()
            )
        }

        // Persist settings, OPRA active-only cache rule, and per-output-device AutoEQ profile
        if (persistActiveProfile) {
            persistGlobalEqPrefs(updatedPre)

            val activeDevice = usbAudioManager.activeOutputDevice.value
            if (updatedPre.rememberPerOutputDevice && activeDevice.key.isNotBlank()) {
                EqPrefs.saveDeviceProfile(
                    activeDevice.key,
                    AutoEqDeviceSwitchPlanner.buildProfile(
                        deviceKey = activeDevice.key,
                        deviceName = activeDevice.displayName,
                        state = updatedPre
                    )
                )
            }
        }

        val savedProfileCount = EqPrefs.getDeviceProfilesMap().size
        _eqState.value = updatedPre.copy(
            outputRouteStatus = route,
            isUsbHardwareVolumeActive = hwVolActive,
            savedDeviceProfileCount = savedProfileCount
        )

        runCatching { updateAudioOffloadPreferences() }
    }

    private fun handleAudioOutputDeviceChangedForEq(device: AudioOutputDevice) {
        val current = _eqState.value
        val previousKey = lastBoundOutputDeviceKey
        val previousHasSaved = previousKey != null && EqPrefs.getDeviceProfile(previousKey) != null
        val savedForNew = EqPrefs.getDeviceProfile(device.key)

        val plan = AutoEqDeviceSwitchPlanner.planDeviceSwitch(
            currentState = current,
            previousDeviceKey = previousKey,
            newDevice = device,
            previousDeviceHasSavedProfile = previousHasSaved,
            savedProfileForNewDevice = savedForNew
        )
        lastBoundOutputDeviceKey = device.key

        plan.snapshotPreviousProfile?.let { (prevKey, profile) ->
            EqPrefs.saveDeviceProfile(prevKey, profile)
            AppLogger.i(
                "AME_EQ",
                "AutoEQ snapshotted outgoing output device profile: key='$prevKey', enabled=${profile.eqEnabled}, mode=${profile.mode}"
            )
        }

        if (plan.shouldClearOpraCache) {
            EqPrefs.clearActiveOpraCache()
        }

        val savedCount = EqPrefs.getDeviceProfilesMap().size
        _eqState.value = plan.nextState.copy(savedDeviceProfileCount = savedCount)

        if (plan.restoredFromProfile || plan.resetToDefaultForUnconfigured) {
            persistGlobalEqPrefs(_eqState.value)
            recomputeAndApplyEq(persistActiveProfile = false)
            AppLogger.i(
                "AME_EQ",
                "AutoEQ switched output device ${previousKey ?: "<init>"} -> ${device.key} ('${device.displayName}', type=${device.type}): " +
                    "restored=${plan.restoredFromProfile}, resetNeutral=${plan.resetToDefaultForUnconfigured}, " +
                    "enabled=${_eqState.value.isEnabled}, mode=${_eqState.value.mode}, " +
                    "presetA=${_eqState.value.selectedHeadphoneA?.displayName ?: "-"}"
            )
        } else {
            updateEqOutputRouteStatus()
            if (previousKey != device.key) {
                AppLogger.i(
                    "AME_EQ",
                    "Audio output device bound: ${previousKey ?: "<init>"} -> ${device.key} ('${device.displayName}', type=${device.type}), " +
                        "rememberPerOutputDevice=${current.rememberPerOutputDevice}"
                )
            }
        }
    }

    override fun setEqEnabled(enabled: Boolean) {
        if (_eqState.value.isEnabled == enabled) return
        _eqState.value = _eqState.value.copy(isEnabled = enabled)
        recomputeAndApplyEq()
    }

    override fun setEqMode(mode: EqMode) {
        val current = _eqState.value
        if (current.mode == mode) {
            if (mode != EqMode.MANUAL && current.opraCatalog.isEmpty() && !current.isOpraLoading) {
                refreshOpraCatalog(forceRefresh = false)
            }
            return
        }
        val nextA = if (mode == EqMode.MANUAL) null else current.selectedHeadphoneA
        val nextB = if (mode == EqMode.HEADPHONE_MATCH) current.selectedHeadphoneB else null
        if (mode == EqMode.MANUAL) {
            EqPrefs.clearActiveOpraCache()
        }
        _eqState.value = current.copy(
            mode = mode,
            selectedHeadphoneA = nextA,
            selectedHeadphoneB = nextB
        )
        recomputeAndApplyEq()
        if (mode != EqMode.MANUAL && _eqState.value.opraCatalog.isEmpty() && !_eqState.value.isOpraLoading) {
            refreshOpraCatalog(forceRefresh = false)
        }
    }

    override fun setManualEqStyle(style: ManualEqStyle) {
        if (_eqState.value.manualEqStyle == style) return
        _eqState.value = _eqState.value.copy(manualEqStyle = style)
        recomputeAndApplyEq()
    }

    override fun updateManualEqBands(bands: List<EqBand>) {
        _eqState.value = _eqState.value.copy(manualBands = bands)
        recomputeAndApplyEq()
    }

    override fun updateGraphicEqGains(gainsDb: List<Double>) {
        val normalized = GraphicEqDefaults.normalizeGains(gainsDb)
        _eqState.value = _eqState.value.copy(graphicEqGainsDb = normalized)
        recomputeAndApplyEq()
    }

    override fun convertGraphicEqToParametric() {
        val current = _eqState.value
        val converted = GraphicEqDefaults.toEqBands(
            gains = current.graphicEqGainsDb,
            includeZeroBands = false
        )
        if (converted.isEmpty()) return
        EqPrefs.clearActiveOpraCache()
        _eqState.value = current.copy(
            mode = EqMode.MANUAL,
            manualEqStyle = ManualEqStyle.PARAMETRIC,
            manualBands = converted,
            selectedHeadphoneA = null,
            selectedHeadphoneB = null
        )
        recomputeAndApplyEq()
    }

    override fun setEqAutoPreamp(enabled: Boolean) {
        if (_eqState.value.autoPreampEnabled == enabled) return
        _eqState.value = _eqState.value.copy(autoPreampEnabled = enabled)
        recomputeAndApplyEq()
    }

    override fun setEqPreampOffsetDb(offsetDb: Double) {
        val clamped = if (offsetDb.isFinite()) offsetDb.coerceIn(-12.0, 12.0) else 0.0
        _eqState.value = _eqState.value.copy(preampOffsetDb = clamped)
        recomputeAndApplyEq()
    }

    override fun setEqManualPreampDb(preampDb: Double) {
        val clamped = if (preampDb.isFinite()) preampDb.coerceIn(-24.0, 12.0) else 0.0
        _eqState.value = _eqState.value.copy(manualPreampDb = clamped)
        recomputeAndApplyEq()
    }

    override fun selectOpraHeadphoneA(preset: OpraHeadphonePreset?) {
        squigFitJobA?.cancel()
        squigFitJobA = null
        if (preset == null) {
            val current = _eqState.value
            _eqState.value = current.copy(
                selectedHeadphoneA = null,
                isFittingSquigEq = squigFitJobB?.isActive == true
            )
            if (current.selectedHeadphoneB == null) {
                EqPrefs.clearActiveOpraCache()
            }
            recomputeAndApplyEq()
            return
        }
        if (preset.squigMeasurement != null && preset.bands.isEmpty()) {
            fitAndApplySquigPreset(preset = preset, isSlotA = true)
            return
        }
        _eqState.value = _eqState.value.copy(
            selectedHeadphoneA = preset,
            opraError = null,
            isFittingSquigEq = squigFitJobB?.isActive == true
        )
        recomputeAndApplyEq()
    }

    override fun selectOpraHeadphoneB(preset: OpraHeadphonePreset?) {
        squigFitJobB?.cancel()
        squigFitJobB = null
        if (preset == null) {
            val current = _eqState.value
            _eqState.value = current.copy(
                selectedHeadphoneB = null,
                isFittingSquigEq = squigFitJobA?.isActive == true
            )
            if (current.selectedHeadphoneA == null) {
                EqPrefs.clearActiveOpraCache()
            }
            recomputeAndApplyEq()
            return
        }
        if (preset.squigMeasurement != null && preset.bands.isEmpty()) {
            fitAndApplySquigPreset(preset = preset, isSlotA = false)
            return
        }
        _eqState.value = _eqState.value.copy(
            selectedHeadphoneB = preset,
            opraError = null,
            isFittingSquigEq = squigFitJobA?.isActive == true
        )
        recomputeAndApplyEq()
    }

    private fun fitAndApplySquigPreset(
        preset: OpraHeadphonePreset,
        isSlotA: Boolean
    ) {
        val targetCurve = _eqState.value.squigTargetCurve
        val sampleRate = currentEqSampleRate()
        _eqState.value = _eqState.value.copy(
            isFittingSquigEq = true,
            opraError = null
        )
        val job = scope.launch {
            val result = squiglinkRepository.resolveAndFitPreset(
                preset = preset,
                targetCurve = targetCurve,
                sampleRate = sampleRate
            )
            val otherActive = if (isSlotA) squigFitJobB?.isActive == true else squigFitJobA?.isActive == true
            result.onSuccess { fitted ->
                val current = _eqState.value
                _eqState.value = if (isSlotA) {
                    current.copy(
                        selectedHeadphoneA = fitted,
                        isFittingSquigEq = otherActive,
                        opraError = null
                    )
                } else {
                    current.copy(
                        selectedHeadphoneB = fitted,
                        isFittingSquigEq = otherActive,
                        opraError = null
                    )
                }
                recomputeAndApplyEq()
            }.onFailure { err ->
                _eqState.value = _eqState.value.copy(
                    isFittingSquigEq = otherActive,
                    opraError = err.message ?: "频响下载或拟合失败"
                )
                AppLogger.w("AME_SQUIG", "Failed to fit '${preset.displayName}': ${err.message}")
            }
        }
        if (isSlotA) {
            squigFitJobA = job
        } else {
            squigFitJobB = job
        }
    }

    override fun saveUserEqPreset(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val current = _eqState.value
        val normalizedGains = GraphicEqDefaults.normalizeGains(current.graphicEqGainsDb)
        val isGraphic = current.mode == EqMode.MANUAL && current.manualEqStyle == ManualEqStyle.GRAPHIC
        val preset = UserEqPreset(
            id = "preset_${System.currentTimeMillis()}",
            name = trimmed,
            bands = if (isGraphic) GraphicEqDefaults.toEqBands(normalizedGains) else current.manualBands,
            autoPreamp = current.autoPreampEnabled,
            manualPreampDb = current.manualPreampDb,
            preampOffsetDb = current.preampOffsetDb,
            manualEqStyle = if (isGraphic) ManualEqStyle.GRAPHIC else ManualEqStyle.PARAMETRIC,
            graphicEqGainsDb = if (isGraphic) normalizedGains else emptyList()
        )
        val updated = current.userPresets + preset
        _eqState.value = current.copy(userPresets = updated)
        EqPrefs.setUserPresets(updated)
    }

    override fun applyUserEqPreset(preset: UserEqPreset) {
        EqPrefs.clearActiveOpraCache()
        val current = _eqState.value
        val isGraphic = preset.manualEqStyle == ManualEqStyle.GRAPHIC &&
            preset.graphicEqGainsDb.size == GraphicEqDefaults.BAND_COUNT
        _eqState.value = current.copy(
            mode = EqMode.MANUAL,
            manualEqStyle = if (isGraphic) ManualEqStyle.GRAPHIC else ManualEqStyle.PARAMETRIC,
            manualBands = if (isGraphic) current.manualBands else preset.bands,
            graphicEqGainsDb = if (isGraphic) {
                GraphicEqDefaults.normalizeGains(preset.graphicEqGainsDb)
            } else {
                current.graphicEqGainsDb
            },
            autoPreampEnabled = preset.autoPreamp,
            manualPreampDb = preset.manualPreampDb,
            preampOffsetDb = preset.preampOffsetDb,
            selectedHeadphoneA = null,
            selectedHeadphoneB = null
        )
        recomputeAndApplyEq()
    }

    override fun deleteUserEqPreset(presetId: String) {
        val updated = _eqState.value.userPresets.filterNot { it.id == presetId }
        _eqState.value = _eqState.value.copy(userPresets = updated)
        EqPrefs.setUserPresets(updated)
    }

    override fun setEqRememberPerOutputDevice(enabled: Boolean) {
        _eqState.value = _eqState.value.copy(rememberPerOutputDevice = enabled)
        EqPrefs.setRememberPerOutputDevice(enabled)
        if (enabled) {
            val activeDevice = usbAudioManager.activeOutputDevice.value
            if (activeDevice.key.isNotBlank() && EqPrefs.getDeviceProfile(activeDevice.key) == null) {
                EqPrefs.saveDeviceProfile(
                    activeDevice.key,
                    AutoEqDeviceSwitchPlanner.buildProfile(
                        deviceKey = activeDevice.key,
                        deviceName = activeDevice.displayName,
                        state = _eqState.value
                    )
                )
            }
            _eqState.value = _eqState.value.copy(
                savedDeviceProfileCount = EqPrefs.getDeviceProfilesMap().size
            )
        }
    }

    override fun setUsbPreferHardwareVolume(enabled: Boolean) {
        _eqState.value = _eqState.value.copy(preferUsbHardwareVolume = enabled)
        EqPrefs.setPreferUsbHardwareVolume(enabled)
        usbAudioSink?.setPreferHardwareVolume(enabled)
        applyEffectiveVolume()
    }

    override fun setEqCatalogSource(source: EqCatalogSource) {
        val current = _eqState.value
        if (current.catalogSource == source) return
        EqPrefs.setCatalogSource(source)
        _eqState.value = current.copy(
            catalogSource = source,
            opraCatalog = emptyList(),
            opraError = null
        )
        refreshOpraCatalog(forceRefresh = false)
    }

    override fun setSquigTargetCurve(target: SquigTargetCurve) {
        val current = _eqState.value
        if (current.squigTargetCurve == target) return
        EqPrefs.setSquigTargetCurve(target)
        val relabeledCatalog = if (current.catalogSource == EqCatalogSource.SQUIGLINK) {
            squiglinkRepository.relabelCatalogTarget(current.opraCatalog, target)
        } else {
            current.opraCatalog
        }
        _eqState.value = current.copy(
            squigTargetCurve = target,
            opraCatalog = relabeledCatalog
        )
        // Re-fit active Squig.link headphone(s) immediately using cached raw FR curves
        current.selectedHeadphoneA?.takeIf { it.squigMeasurement != null }?.let { activeA ->
            squigFitJobA?.cancel()
            fitAndApplySquigPreset(activeA.copy(bands = emptyList()), isSlotA = true)
        }
        if (current.mode == EqMode.HEADPHONE_MATCH) {
            current.selectedHeadphoneB?.takeIf { it.squigMeasurement != null }?.let { activeB ->
                squigFitJobB?.cancel()
                fitAndApplySquigPreset(activeB.copy(bands = emptyList()), isSlotA = false)
            }
        }
    }

    override fun refreshOpraCatalog(forceRefresh: Boolean) {
        val current = _eqState.value
        if (!forceRefresh && (current.opraCatalog.isNotEmpty() || current.isOpraLoading)) return
        opraFetchJob?.cancel()
        val source = current.catalogSource
        val targetCurve = current.squigTargetCurve
        _eqState.value = current.copy(isOpraLoading = true, opraError = null)
        AppLogger.i("AME_OPRA", "refreshOpraCatalog started (source=$source, forceRefresh=$forceRefresh)")
        opraFetchJob = scope.launch {
            val result = when (source) {
                EqCatalogSource.SQUIGLINK -> squiglinkRepository.fetchOnlineCatalog(
                    forceRefresh = forceRefresh,
                    targetCurve = targetCurve
                )
                EqCatalogSource.OPRA -> opraRepository.fetchOnlineCatalog(forceRefresh = forceRefresh)
            }
            // Discard stale result if user switched catalog source while fetching
            if (_eqState.value.catalogSource != source) return@launch
            result.onSuccess { catalog ->
                _eqState.value = _eqState.value.copy(
                    isOpraLoading = false,
                    opraError = null,
                    opraCatalog = catalog
                )
                AppLogger.i("AME_OPRA", "refreshOpraCatalog applied ${catalog.size} presets from $source to EqState")
            }.onFailure { err ->
                val defaultMsg = if (source == EqCatalogSource.SQUIGLINK) {
                    "无法加载 Squig.link 在线目录"
                } else {
                    "无法加载 OPRA 在线目录"
                }
                _eqState.value = _eqState.value.copy(
                    isOpraLoading = false,
                    opraError = err.message ?: defaultMsg
                )
                AppLogger.w("AME_OPRA", "refreshOpraCatalog ($source) failed: ${err.message}")
            }
        }
    }

    override fun clearUrlCache() {
        resolvedUrlCache.clear()
        resolvedDetailsCache.clear()
        activeCacheKeyMap.clear()
        probedDurationCache.clear()
        AppLogger.i("[AME_ONLINE_PLAY]", ">>> Manually cleared resolved URL cache")
    }

    override fun release() {
        if (isReleased) return
        isReleased = true
        fadeJob?.cancel()
        qualitySwitchJob?.cancel()
        interTrackWaitJob?.cancel()
        prefetchLoudnessJob?.cancel()
        durationProbeJob?.cancel()
        opraFetchJob?.cancel()
        squigFitJobA?.cancel()
        squigFitJobB?.cancel()
        loudnessManager.cancelPrefetch()
        persistPlaylistJob?.cancel()
        scanJob?.cancel()
        loudnessJob?.cancel()
        inflightUrlFetches.values.forEach { it.cancel() }
        inflightUrlFetches.clear()
        isInterTrackWaiting = false
        isFadingOut = false
        applyEffectiveVolume(1.0f)
        playHistoryReporter.close()
        listenTogetherManager.release()
        islandManager.cancelIsland()
        scope.cancel()
        networkCallback?.let { cb ->
            runCatching {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                cm?.unregisterNetworkCallback(cb)
            }
            networkCallback = null
        }
        try {
            context.unregisterReceiver(volumeReceiver)
        } catch (_: Exception) {}
        try {
            context.contentResolver.unregisterContentObserver(volumeObserver)
        } catch (_: Exception) {}
        usbAudioSink?.detachFromPlayer()
        usbAudioSink?.release()
        usbAudioSink = null
        parametricEqAudioProcessor.release()
        runCatching { exoPlayer.release() }
        if (isAudioCacheInitialized) {
            runCatching { audioCache.release() }
        }
        mediaMap.clear()
        resolvedUrlCache.clear()
        resolvedDetailsCache.clear()
    }

    /**
     * 当用户为本地曲目手动搜索并嵌入网易云元数据后，立即同步当前播放队列与正在播放的曲目，
     * 清理旧封面缓存并重新解析内嵌封面与内嵌歌词，无需切歌即可实时生效。
     */
    fun refreshLocalTrackMetadata(updatedMedia: PlayableMedia.LocalNcm) {
        val coverDir = File(context.cacheDir, "covers")
        runCatching { File(coverDir, "embedded_v2_${updatedMedia.uri.hashCode()}.jpg").delete() }
        runCatching { File(coverDir, "embedded_${updatedMedia.uri.hashCode()}.jpg").delete() }

        val curList = _playlist.value
        var listChanged = false
        val newList = curList.map { item ->
            if (item is PlayableMedia.LocalNcm && item.uri == updatedMedia.uri) {
                listChanged = true
                mediaMap.remove(item.id)
                mediaMap[updatedMedia.id] = updatedMedia
                updatedMedia
            } else {
                item
            }
        }
        if (listChanged) {
            _playlist.value = newList
        }

        val active = _currentMedia.value
        if (active is PlayableMedia.LocalNcm && active.uri == updatedMedia.uri) {
            mediaMap.remove(active.id)
            mediaMap[updatedMedia.id] = updatedMedia
            _currentMedia.value = sanitizeMediaForSource(updatedMedia, _playlistSourceType.value)
            activeTrackTaskKey = null
            onTrackChanged(updatedMedia)
        }
        if (listChanged) {
            saveLastPlaybackState()
        }
    }

    // --- Helpers ---

    private fun buildMediaItem(
        media: PlayableMedia,
        includeLocalArtworkBytes: Boolean = false,
        reloadToken: String? = null
    ): MediaItem {
        val uriStr = if (media is PlayableMedia.Online) {
            if (reloadToken != null) {
                "https://music.126.net/ncm/${media.id}?reload=$reloadToken"
            } else {
                "https://music.126.net/ncm/${media.id}"
            }
        } else {
            media.encodeUri()
        }

        val effectiveSource = effectiveSourceTypeFor(media)
        val allowEmbeddedLocalArt = media is PlayableMedia.LocalNcm &&
            (effectiveSource == PlaylistSourceType.ONLINE || media.hasEmbeddedNcmMetadata)
        val embeddedCacheFile = if (allowEmbeddedLocalArt && media is PlayableMedia.LocalNcm) {
            File(File(context.cacheDir, "covers"), "embedded_v2_${media.uri.hashCode()}.jpg")
        } else null
        val localCoverBytes = if (includeLocalArtworkBytes && embeddedCacheFile != null && embeddedCacheFile.exists()) {
            runCatching { embeddedCacheFile.readBytes() }.getOrNull()?.takeIf { LocalMediaMetadataHelper.isValidImageHeader(it) }
        } else null

        val initialArtworkUrl = if (effectiveSource == PlaylistSourceType.LOCAL) {
            when {
                embeddedCacheFile != null && embeddedCacheFile.exists() -> "file://${embeddedCacheFile.absolutePath}"
                allowEmbeddedLocalArt -> media.coverUrl
                else -> media.coverUrl?.takeIf { it.startsWith("file://") || it.startsWith("content://") }
            }
        } else {
            media.coverUrl?.takeUnless { it.contains("/covers/embedded_") && !it.contains("/covers/embedded_v2_") }
        }

        val metadata = MediaMetadataHelper.buildTrackMediaMetadata(
            title = media.title,
            artist = media.artist,
            album = media.album,
            durationMs = media.durationMs,
            remoteArtworkUrl = initialArtworkUrl,
            localArtworkBytes = localCoverBytes
        )

        val builder = MediaItem.Builder()
            .setMediaId(media.id)
            .setUri(uriStr.toUri())
            .setCustomCacheKey(media.id)
            .setMediaMetadata(metadata)

        if (media is PlayableMedia.LocalNcm && media.isNcm) {
            builder.setCustomCacheKey("ncm:${media.id}")
        }

        return builder.build()
    }
}
