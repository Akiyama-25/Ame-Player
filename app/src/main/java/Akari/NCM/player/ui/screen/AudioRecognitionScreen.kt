package Akari.NCM.player.ui.screen

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaylistSourceType
import Akari.NCM.player.core.PlayerController
import Akari.NCM.player.core.PlayerState
import Akari.NCM.player.core.recognition.AudioRecognitionSource
import Akari.NCM.player.core.recognition.NcmFingerprintEngine
import Akari.NCM.player.core.recognition.RecognizedSongMatch
import Akari.NCM.player.core.recognition.TrimmedMediaInfo
import Akari.NCM.player.data.CustomPlaylist
import Akari.NCM.player.data.PlaylistManager
import Akari.NCM.player.data.recognition.AudioCaptureForegroundService
import Akari.NCM.player.data.recognition.AudioRecognitionLiveNotificationManager
import Akari.NCM.player.data.recognition.AudioCaptureManager
import Akari.NCM.player.data.recognition.AudioTrimRangeHelper
import Akari.NCM.player.data.recognition.LiveCaptureProgress
import Akari.NCM.player.data.recognition.MediaFileAudioDecoder
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

private enum class TrimDragTarget { NONE, START, END, WINDOW }

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * 听歌识曲页面：
 * 支持外部环境音（麦克风）、设备内播放（Android 10+ AudioPlaybackCapture）与本地音/视频文件（15秒内自由裁剪）三种识曲模式。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioRecognitionScreen(
    playerState: PlayerState,
    playerController: PlayerController,
    ncmApi: NcmApi,
    playlistManager: PlaylistManager,
    onBack: () -> Unit,
    onSongActionClick: (PlayableMedia, CustomPlaylist?) -> Unit,
    onSearchRecognizedSong: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val currentMedia by playerState.currentMedia.collectAsState()
    val isMainPlaying by playerState.isPlaying.collectAsState()

    var selectedSource by remember {
        mutableStateOf(AudioRecognitionLiveNotificationManager.lastSource ?: AudioRecognitionSource.MICROPHONE)
    }

    // 实时采集识别状态
    var isRecognizing by remember { mutableStateOf(false) }
    var liveProgress by remember { mutableStateOf(LiveCaptureProgress()) }
    var recognitionJob by remember { mutableStateOf<Job?>(null) }

    // 识别结果与错误提示（点击实时通知返回时可立即恢复最近一次识曲结果）
    var recognizedMatches by remember {
        mutableStateOf(AudioRecognitionLiveNotificationManager.lastRecognizedMatches)
    }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var hasAttemptedRecognition by remember {
        mutableStateOf(AudioRecognitionLiveNotificationManager.lastRecognizedMatches.isNotEmpty())
    }
    var lastStatusSummary by remember {
        mutableStateOf(AudioRecognitionLiveNotificationManager.lastStatusSummary)
    }

    // 媒体文件选择与裁剪状态
    var selectedFileUri by remember { mutableStateOf<Uri?>(null) }
    var mediaInfo by remember { mutableStateOf<TrimmedMediaInfo?>(null) }
    var isInspectingFile by remember { mutableStateOf(false) }
    var trimStartMs by remember { mutableLongStateOf(0L) }
    var trimEndMs by remember { mutableLongStateOf(0L) }

    // 裁剪片段试听播放器（延迟创建，离开或切换时自动释放）
    var previewPlayer by remember { mutableStateOf<ExoPlayer?>(null) }
    var isPreviewPlaying by remember { mutableStateOf(false) }
    var previewPositionMs by remember { mutableLongStateOf(0L) }

    // 待授权后自动触发的动作标志
    var pendingStartSource by remember { mutableStateOf<AudioRecognitionSource?>(null) }

    // 麦克风权限状态（仅在触发识别或点击授权按钮时申请，并在从系统设置返回后自动刷新）
    var hasRecordAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }
    var micPermissionPermanentlyDenied by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val grantedNow = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                hasRecordAudioPermission = grantedNow
                if (grantedNow) {
                    micPermissionPermanentlyDenied = false
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun openAppPermissionSettings() {
        runCatching {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure { e ->
            AppLogger.w("AME_AUDIO_MATCH", "Failed to open app settings: ${e.message}")
            Toast.makeText(context, "请在系统设置中为本应用开启麦克风权限", Toast.LENGTH_SHORT).show()
        }
    }

    fun stopPreviewPlayback() {
        previewPlayer?.let { player ->
            runCatching {
                player.pause()
            }
        }
        isPreviewPlaying = false
    }

    fun releasePreviewPlayer() {
        previewPlayer?.let { player ->
            runCatching {
                player.stop()
                player.release()
            }
        }
        previewPlayer = null
        isPreviewPlaying = false
        previewPositionMs = trimStartMs
    }

    suspend fun publishMatchResultLiveNotification(
        matches: List<RecognizedSongMatch>,
        summary: String,
        source: AudioRecognitionSource
    ) {
        val topMatch = matches.firstOrNull() ?: return
        // 先即时更新实时通知文字，再异步加载歌曲封面作为缩略图嵌入
        AudioRecognitionLiveNotificationManager.showMatchResult(
            context = context,
            matches = matches,
            statusSummary = summary,
            source = source,
            coverBitmap = null
        )
        val coverBitmap = AudioRecognitionLiveNotificationManager.loadCoverThumbnailBitmap(
            topMatch.song.coverUrl
        )
        if (coverBitmap != null) {
            AudioRecognitionLiveNotificationManager.showMatchResult(
                context = context,
                matches = matches,
                statusSummary = summary,
                source = source,
                coverBitmap = coverBitmap
            )
        }
    }

    fun stopActiveRecognition(cancelNotification: Boolean = true) {
        val wasActive = isRecognizing || recognitionJob?.isActive == true
        recognitionJob?.cancel()
        recognitionJob = null
        isRecognizing = false
        AudioCaptureForegroundService.stop(context, keepNotification = !cancelNotification)
        if (cancelNotification && wasActive) {
            AudioRecognitionLiveNotificationManager.cancel(context)
        }
    }

    // 退出界面时彻底清理进行中的录音、投影服务与试听播放器（已完成的识曲结果实时通知保留供点击返回）
    DisposableEffect(Unit) {
        onDispose {
            val wasActive = recognitionJob?.isActive == true
            recognitionJob?.cancel()
            AudioCaptureForegroundService.stop(context, keepNotification = !wasActive)
            if (wasActive) {
                AudioRecognitionLiveNotificationManager.cancel(context)
            }
            previewPlayer?.let { p ->
                runCatching {
                    p.stop()
                    p.release()
                }
            }
            previewPlayer = null
        }
    }

    // 试听播放进度轮询：自动在 trimEndMs 停止并回到起点
    LaunchedEffect(isPreviewPlaying, trimStartMs, trimEndMs, previewPlayer) {
        val player = previewPlayer
        if (isPreviewPlaying && player != null) {
            while (isActive && isPreviewPlaying) {
                val pos = player.currentPosition
                previewPositionMs = pos.coerceIn(trimStartMs, trimEndMs)
                if (pos >= trimEndMs || player.playbackState == Player.STATE_ENDED) {
                    player.pause()
                    player.seekTo(trimStartMs)
                    previewPositionMs = trimStartMs
                    isPreviewPlaying = false
                    break
                }
                delay(40)
            }
        }
    }

    fun startMicrophoneRecognition() {
        stopPreviewPlayback()
        stopActiveRecognition()
        // 识别外部环境音时若本应用正在播放，自动暂停避免麦克风录到自身播放
        if (isMainPlaying) {
            playerController.pause()
        }
        AudioRecognitionLiveNotificationManager.clearCachedResult()
        errorMessage = null
        recognizedMatches = emptyList()
        hasAttemptedRecognition = true
        lastStatusSummary = null
        isRecognizing = true
        liveProgress = LiveCaptureProgress(statusText = "正在启动麦克风聆听...")
        AudioRecognitionLiveNotificationManager.showRecognizing(
            context = context,
            source = AudioRecognitionSource.MICROPHONE,
            statusText = "正在启动麦克风聆听...",
            isMatching = false,
            force = true
        )

        recognitionJob = scope.launch {
            var matchedSuccess = false
            try {
                val result = AudioCaptureManager.captureAndRecognize(
                    source = AudioRecognitionSource.MICROPHONE,
                    ncmApi = ncmApi,
                    onProgress = { progress ->
                        liveProgress = progress
                        AudioRecognitionLiveNotificationManager.showRecognizing(
                            context = context,
                            source = AudioRecognitionSource.MICROPHONE,
                            statusText = progress.statusText,
                            isMatching = progress.attemptCount > 0 || AudioRecognitionLiveNotificationManager.isMatchingPhase(progress.statusText),
                            elapsedSec = progress.elapsedSec,
                            maxDurationSec = progress.maxDurationSec
                        )
                    }
                )
                if (result.matches.isNotEmpty()) {
                    matchedSuccess = true
                    val summary = "已通过环境音识别到 ${result.matches.size} 首匹配歌曲"
                    recognizedMatches = result.matches
                    lastStatusSummary = summary
                    publishMatchResultLiveNotification(
                        matches = result.matches,
                        summary = summary,
                        source = AudioRecognitionSource.MICROPHONE
                    )
                } else {
                    errorMessage = result.message?.takeIf { it.isNotBlank() && result.apiCode != 200 }
                        ?: "未识别到匹配歌曲，请靠近音源或换一段旋律再试"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.e("AME_AUDIO_MATCH", "Microphone recognition failed", e)
                errorMessage = e.message ?: "听歌识曲失败，请稍后重试"
            } finally {
                if (!matchedSuccess) {
                    AudioRecognitionLiveNotificationManager.cancel(context)
                }
                isRecognizing = false
            }
        }
    }

    // MediaProjection 授权回调（设备内录）
    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { activityResult ->
        val data = activityResult.data
        if (activityResult.resultCode != Activity.RESULT_OK || data == null) {
            Toast.makeText(context, "已取消设备内录授权", Toast.LENGTH_SHORT).show()
            return@rememberLauncherForActivityResult
        }

        stopPreviewPlayback()
        stopActiveRecognition()
        AudioRecognitionLiveNotificationManager.clearCachedResult()
        errorMessage = null
        recognizedMatches = emptyList()
        hasAttemptedRecognition = true
        lastStatusSummary = null
        isRecognizing = true
        liveProgress = LiveCaptureProgress(statusText = "正在初始化设备内录...")

        recognitionJob = scope.launch {
            var matchedSuccess = false
            try {
                val projection = AudioCaptureForegroundService.acquireProjection(
                    context = context,
                    resultCode = activityResult.resultCode,
                    resultData = data,
                    onRevoked = {
                        scope.launch(Dispatchers.Main) {
                            stopActiveRecognition()
                        }
                    }
                )
                if (projection == null) {
                    errorMessage = "无法启动设备内录服务，请确认已授予屏幕/音频捕获权限"
                    return@launch
                }

                val result = AudioCaptureManager.captureAndRecognize(
                    source = AudioRecognitionSource.INTERNAL_PLAYBACK,
                    ncmApi = ncmApi,
                    mediaProjection = projection,
                    onProgress = { progress ->
                        liveProgress = progress
                        AudioRecognitionLiveNotificationManager.showRecognizing(
                            context = context,
                            source = AudioRecognitionSource.INTERNAL_PLAYBACK,
                            statusText = progress.statusText,
                            isMatching = progress.attemptCount > 0 || AudioRecognitionLiveNotificationManager.isMatchingPhase(progress.statusText),
                            elapsedSec = progress.elapsedSec,
                            maxDurationSec = progress.maxDurationSec
                        )
                    }
                )
                if (result.matches.isNotEmpty()) {
                    matchedSuccess = true
                    val summary = "已通过设备内录识别到 ${result.matches.size} 首匹配歌曲"
                    recognizedMatches = result.matches
                    lastStatusSummary = summary
                    AudioCaptureForegroundService.stop(context, keepNotification = true)
                    publishMatchResultLiveNotification(
                        matches = result.matches,
                        summary = summary,
                        source = AudioRecognitionSource.INTERNAL_PLAYBACK
                    )
                } else {
                    errorMessage = result.message?.takeIf { it.isNotBlank() && result.apiCode != 200 }
                        ?: "未识别到设备内播放的歌曲，请确认其他应用正在播放音乐且允许音频捕获"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.e("AME_AUDIO_MATCH", "Internal playback recognition failed", e)
                errorMessage = e.message ?: "设备内录识别失败，请重试"
            } finally {
                if (!matchedSuccess) {
                    AudioCaptureForegroundService.stop(context, keepNotification = false)
                    AudioRecognitionLiveNotificationManager.cancel(context)
                }
                isRecognizing = false
            }
        }
    }

    fun launchInternalPlaybackConsent() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            errorMessage = "设备内录需要 Android 10 (API 29) 及以上系统"
            return
        }
        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mpm == null) {
            errorMessage = "当前设备不支持音频内录"
            return
        }
        runCatching {
            projectionLauncher.launch(mpm.createScreenCaptureIntent())
        }.onFailure { e ->
            AppLogger.e("AME_AUDIO_MATCH", "Failed to launch MediaProjection intent", e)
            errorMessage = "无法调起设备内录授权窗口：${e.message}"
        }
    }

    // 麦克风权限请求（环境音与设备内录的 AudioRecord 均需要 RECORD_AUDIO）
    val recordPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val next = pendingStartSource
        pendingStartSource = null
        hasRecordAudioPermission = granted
        if (!granted) {
            val activity = context.findActivity()
            val canAskAgain = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
            if (!canAskAgain) {
                micPermissionPermanentlyDenied = true
                errorMessage = "麦克风权限已被拒绝，请前往系统设置开启录音权限后再使用环境音识曲"
                Toast.makeText(context, "请前往系统设置开启麦克风权限", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "需要录音权限才能进行听歌识曲", Toast.LENGTH_SHORT).show()
            }
            return@rememberLauncherForActivityResult
        }
        micPermissionPermanentlyDenied = false
        errorMessage = null
        when (next) {
            AudioRecognitionSource.MICROPHONE -> startMicrophoneRecognition()
            AudioRecognitionSource.INTERNAL_PLAYBACK -> launchInternalPlaybackConsent()
            else -> Unit
        }
    }

    // 切换模式时仅同步当前麦克风权限状态，不自动弹出系统权限申请弹窗
    LaunchedEffect(selectedSource) {
        if (selectedSource == AudioRecognitionSource.MICROPHONE ||
            selectedSource == AudioRecognitionSource.INTERNAL_PLAYBACK
        ) {
            hasRecordAudioPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun requestAndStartLiveRecognition(source: AudioRecognitionSource) {
        if (source == AudioRecognitionSource.INTERNAL_PLAYBACK && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            errorMessage = "设备内录需要 Android 10 (API 29) 及以上系统"
            return
        }
        val hasAudioPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        hasRecordAudioPermission = hasAudioPermission

        if (!hasAudioPermission) {
            if (micPermissionPermanentlyDenied) {
                openAppPermissionSettings()
                return
            }
            pendingStartSource = source
            recordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            when (source) {
                AudioRecognitionSource.MICROPHONE -> startMicrophoneRecognition()
                AudioRecognitionSource.INTERNAL_PLAYBACK -> launchInternalPlaybackConsent()
                AudioRecognitionSource.MEDIA_FILE -> Unit
            }
        }
    }

    // 选择本地音频或视频文件
    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        stopActiveRecognition()
        releasePreviewPlayer()
        selectedFileUri = uri
        mediaInfo = null
        recognizedMatches = emptyList()
        errorMessage = null
        lastStatusSummary = null
        isInspectingFile = true

        scope.launch {
            try {
                val info = MediaFileAudioDecoder.inspectMediaFile(context, uri)
                mediaInfo = info
                val (defStart, defEnd) = AudioTrimRangeHelper.defaultRange(info.durationMs)
                trimStartMs = defStart
                trimEndMs = defEnd
                previewPositionMs = defStart
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.e("AME_AUDIO_MATCH", "Inspect media file failed", e)
                selectedFileUri = null
                mediaInfo = null
                errorMessage = e.message ?: "无法读取所选音视频文件，请尝试其他文件"
            } finally {
                isInspectingFile = false
            }
        }
    }

    fun toggleTrimPreview() {
        val uri = selectedFileUri ?: return
        if (isPreviewPlaying) {
            stopPreviewPlayback()
            return
        }
        if (isMainPlaying) {
            playerController.pause()
        }
        val player = previewPlayer ?: ExoPlayer.Builder(context).build().also { created ->
            created.setMediaItem(MediaItem.fromUri(uri))
            created.prepare()
            previewPlayer = created
        }
        val startPos = if (previewPositionMs in trimStartMs until (trimEndMs - 150L)) {
            previewPositionMs
        } else {
            trimStartMs
        }
        player.seekTo(startPos)
        previewPositionMs = startPos
        player.play()
        isPreviewPlaying = true
    }

    fun recognizeTrimmedMedia() {
        val uri = selectedFileUri ?: return
        val info = mediaInfo ?: return
        stopPreviewPlayback()
        stopActiveRecognition()

        AudioRecognitionLiveNotificationManager.clearCachedResult()
        errorMessage = null
        recognizedMatches = emptyList()
        hasAttemptedRecognition = true
        lastStatusSummary = null
        isRecognizing = true
        liveProgress = LiveCaptureProgress(statusText = "正在提取裁剪片段音轨...")
        AudioRecognitionLiveNotificationManager.showRecognizing(
            context = context,
            source = AudioRecognitionSource.MEDIA_FILE,
            statusText = "正在提取裁剪片段音轨...",
            isMatching = false,
            force = true
        )

        recognitionJob = scope.launch {
            var matchedSuccess = false
            try {
                val clip = MediaFileAudioDecoder.decodeTrimmedSegment(
                    context = context,
                    uri = uri,
                    startMs = trimStartMs,
                    endMs = trimEndMs
                )
                liveProgress = LiveCaptureProgress(statusText = "正在生成声纹特征...")
                AudioRecognitionLiveNotificationManager.showRecognizing(
                    context = context,
                    source = AudioRecognitionSource.MEDIA_FILE,
                    statusText = "正在生成声纹特征...",
                    isMatching = true,
                    force = true
                )
                val fpResult = withContext(Dispatchers.Default) {
                    NcmFingerprintEngine.fingerprintAdaptive(
                        pcm = clip.pcm,
                        sampleRate = clip.sampleRate,
                        offsetSec = 0.0,
                        durationSec = clip.durationSec
                    )
                }
                liveProgress = LiveCaptureProgress(statusText = "正在匹配网易云曲库...")
                AudioRecognitionLiveNotificationManager.showRecognizing(
                    context = context,
                    source = AudioRecognitionSource.MEDIA_FILE,
                    statusText = "正在匹配网易云曲库...",
                    isMatching = true,
                    force = true
                )
                val result = ncmApi.recognizeAudio(
                    rawData = fpResult.rawData,
                    durationSec = fpResult.formDurationSec,
                    times = 2
                )
                if (result.matches.isNotEmpty()) {
                    matchedSuccess = true
                    val clipDesc = "${AudioTrimRangeHelper.formatTimestamp(trimStartMs)} - ${AudioTrimRangeHelper.formatTimestamp(trimEndMs)}"
                    val summary = "已识别片段 ($clipDesc · ${if (info.isVideo) "视频" else "音频"})"
                    recognizedMatches = result.matches
                    lastStatusSummary = summary
                    publishMatchResultLiveNotification(
                        matches = result.matches,
                        summary = summary,
                        source = AudioRecognitionSource.MEDIA_FILE
                    )
                } else {
                    errorMessage = result.message?.takeIf { it.isNotBlank() && result.apiCode != 200 }
                        ?: "未在当前裁剪片段中识别到歌曲，建议拖动区间选取副歌或人声清晰片段再试"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.e("AME_AUDIO_MATCH", "Trimmed media recognition failed", e)
                errorMessage = e.message ?: "文件识别失败，请调整区间或更换文件重试"
            } finally {
                if (!matchedSuccess) {
                    AudioRecognitionLiveNotificationManager.cancel(context)
                }
                isRecognizing = false
            }
        }
    }

    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            stopActiveRecognition()
                            releasePreviewPlayer()
                            onBack()
                        },
                        modifier = Modifier.testTag("recognition_back_btn")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Spacer(modifier = Modifier.width(4.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "听歌识曲",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "网易云声纹直连匹配",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (recognizedMatches.isNotEmpty() || errorMessage != null) {
                        TextButton(
                            onClick = {
                                stopActiveRecognition()
                                recognizedMatches = emptyList()
                                errorMessage = null
                                hasAttemptedRecognition = false
                                lastStatusSummary = null
                            }
                        ) {
                            Text("清空结果")
                        }
                    }
                }

                // 三模式切换栏：环境音 / 设备内录 / 音视频文件（Material 3 Expressive 分段胶囊）
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .testTag("recognition_mode_selector"),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AudioRecognitionSource.entries.forEach { source ->
                            val isSelected = selectedSource == source
                            val icon = when (source) {
                                AudioRecognitionSource.MICROPHONE -> Icons.Rounded.Mic
                                AudioRecognitionSource.INTERNAL_PLAYBACK -> Icons.Rounded.SurroundSound
                                AudioRecognitionSource.MEDIA_FILE -> Icons.Rounded.AudioFile
                            }
                            Surface(
                                onClick = {
                                    if (selectedSource != source) {
                                        stopActiveRecognition()
                                        stopPreviewPlayback()
                                        selectedSource = source
                                        errorMessage = null
                                    }
                                },
                                shape = RoundedCornerShape(18.dp),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    Color.Transparent
                                },
                                contentColor = if (isSelected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .testTag("recognition_mode_${source.name.lowercase()}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 6.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = source.label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
                .wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = 840.dp),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = navBarBottom + 32.dp
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 主操作区：根据所选来源动态切换
            item(key = "recognition_workspace") {
                AnimatedContent(
                    targetState = selectedSource,
                    transitionSpec = {
                        (fadeIn(tween(280, easing = FastOutSlowInEasing)) togetherWith
                            fadeOut(tween(220, easing = FastOutSlowInEasing))).using(
                            SizeTransform(clip = false) { _, _ ->
                                tween(280, easing = FastOutSlowInEasing)
                            }
                        )
                    },
                    label = "recognition_source_content"
                ) { source ->
                    when (source) {
                        AudioRecognitionSource.MICROPHONE,
                        AudioRecognitionSource.INTERNAL_PLAYBACK -> {
                            LiveCaptureCard(
                                source = source,
                                isRecognizing = isRecognizing,
                                progress = liveProgress,
                                isInternalSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
                                onToggleCapture = {
                                    if (isRecognizing) {
                                        stopActiveRecognition()
                                    } else {
                                        requestAndStartLiveRecognition(source)
                                    }
                                }
                            )
                        }
                        AudioRecognitionSource.MEDIA_FILE -> {
                            MediaFileTrimCard(
                                mediaInfo = mediaInfo,
                                isInspecting = isInspectingFile,
                                isRecognizing = isRecognizing,
                                statusText = liveProgress.statusText,
                                trimStartMs = trimStartMs,
                                trimEndMs = trimEndMs,
                                isPreviewPlaying = isPreviewPlaying,
                                previewPositionMs = previewPositionMs,
                                onPickMedia = {
                                    mediaPickerLauncher.launch(arrayOf("audio/*", "video/*"))
                                },
                                onTrimRangeChanged = { newStart, newEnd ->
                                    trimStartMs = newStart
                                    trimEndMs = newEnd
                                    if (isPreviewPlaying) {
                                        previewPlayer?.seekTo(newStart)
                                    }
                                    previewPositionMs = previewPositionMs.coerceIn(newStart, newEnd)
                                },
                                onTogglePreview = { toggleTrimPreview() },
                                onRecognizeSegment = { recognizeTrimmedMedia() },
                                onCancelRecognition = { stopActiveRecognition() }
                            )
                        }
                    }
                }
            }

            // 环境音模式缺少麦克风权限时的快捷授权 / 去设置入口
            if (selectedSource == AudioRecognitionSource.MICROPHONE && !hasRecordAudioPermission) {
                item(key = "recognition_mic_permission_banner") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("recognition_mic_permission_card"),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MicOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = if (micPermissionPermanentlyDenied) {
                                    "麦克风权限已被拒绝，请前往系统设置开启"
                                } else {
                                    "环境音外录需要麦克风权限"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            FilledTonalButton(
                                onClick = {
                                    if (micPermissionPermanentlyDenied) {
                                        openAppPermissionSettings()
                                    } else {
                                        pendingStartSource = null
                                        recordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(if (micPermissionPermanentlyDenied) "去设置" else "去授权")
                            }
                        }
                    }
                }
            }

            // 错误 / 未命中提示卡片
            if (errorMessage != null) {
                item(key = "recognition_error") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("recognition_error_card"),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = errorMessage.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // 识别成功结果区
            if (recognizedMatches.isNotEmpty()) {
                val topMatch = recognizedMatches.first()
                item(key = "recognition_best_match") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "最佳匹配",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (!lastStatusSummary.isNullOrBlank()) {
                                Text(
                                    text = lastStatusSummary.orEmpty(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        val topLocal = remember(topMatch.song.id) {
                            playlistManager.findLocalMatch(topMatch.song)
                        }
                        val topPlayable = topLocal ?: topMatch.song
                        val isTopCurrent = currentMedia?.id == topMatch.song.id

                        RecognizedBestMatchCard(
                            match = topMatch,
                            isLocalMatch = topLocal != null,
                            isCurrentTrack = isTopCurrent,
                            isPlaying = isMainPlaying && isTopCurrent,
                            onPlay = {
                                val playableList = recognizedMatches.map { m ->
                                    playlistManager.findLocalMatch(m.song) ?: m.song
                                }
                                playerController.loadPlaylist(playableList, 0, PlaylistSourceType.ONLINE)
                                playerController.play()
                            },
                            onSearchInApp = {
                                stopActiveRecognition()
                                releasePreviewPlayer()
                                onSearchRecognizedSong(topMatch.song.title)
                            },
                            onMoreActions = {
                                onSongActionClick(topPlayable, null)
                            }
                        )
                    }
                }

                if (recognizedMatches.size > 1) {
                    item(key = "recognition_candidates_header") {
                        Text(
                            text = "其他候选结果 (${recognizedMatches.size - 1})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }

                    itemsIndexed(
                        items = recognizedMatches.drop(1),
                        key = { idx, item -> "rec_candidate_${item.song.id}_$idx" }
                    ) { offsetIdx, match ->
                        val actualIdx = offsetIdx + 1
                        val localMatch = remember(match.song.id) {
                            playlistManager.findLocalMatch(match.song)
                        }
                        val targetMedia = localMatch ?: match.song
                        val isCurrent = currentMedia?.id == match.song.id
                        val offsetBadge = if (match.startTimeMs > 0L) {
                            "匹配位置 ${AudioTrimRangeHelper.formatTimestamp(match.startTimeMs, showTenths = false)}"
                        } else {
                            null
                        }
                        SongItem(
                            media = targetMedia,
                            isCurrentTrack = isCurrent,
                            isPlaying = isMainPlaying && isCurrent,
                            isLocalMatch = localMatch != null,
                            matchedLyric = offsetBadge,
                            onClick = {
                                val playableList = recognizedMatches.map { m ->
                                    playlistManager.findLocalMatch(m.song) ?: m.song
                                }
                                playerController.loadPlaylist(playableList, actualIdx, PlaylistSourceType.ONLINE)
                                playerController.play()
                            },
                            onActionClick = {
                                onSongActionClick(targetMedia, null)
                            }
                        )
                    }
                }
            } else if (!isRecognizing && !hasAttemptedRecognition && selectedSource != AudioRecognitionSource.MEDIA_FILE) {
                item(key = "recognition_tips") {
                    RecognitionPrivacyHintCard(source = selectedSource)
                }
            }
        }
    }
}

@Composable
private fun LiveCaptureCard(
    source: AudioRecognitionSource,
    isRecognizing: Boolean,
    progress: LiveCaptureProgress,
    isInternalSupported: Boolean,
    onToggleCapture: () -> Unit
) {
    val pulsePhase = if (isRecognizing) {
        val infiniteTransition = rememberInfiniteTransition(label = "pulse_rings")
        val phase by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1800, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "ring_phase"
        )
        phase
    } else {
        0f
    }
    val animatedLevel by animateFloatAsState(
        targetValue = if (isRecognizing) progress.level else 0f,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "audio_level"
    )

    val primaryColor = MaterialTheme.colorScheme.primary
    val containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)
    val enabled = source != AudioRecognitionSource.INTERNAL_PLAYBACK || isInternalSupported

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 脉冲圆环 + 中心按钮
            Box(
                modifier = Modifier.size(196.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val baseRadius = 64.dp.toPx()
                    val maxExpand = 32.dp.toPx()
                    if (isRecognizing) {
                        for (ring in 0..1) {
                            val phase = (pulsePhase + ring * 0.5f) % 1f
                            val radius = baseRadius + phase * maxExpand + animatedLevel * 14.dp.toPx()
                            val alpha = (1f - phase) * (0.25f + animatedLevel * 0.35f)
                            drawCircle(
                                color = primaryColor.copy(alpha = alpha.coerceIn(0f, 0.6f)),
                                radius = radius,
                                center = center
                            )
                        }
                    } else {
                        drawCircle(
                            color = primaryColor.copy(alpha = 0.12f),
                            radius = baseRadius + 10.dp.toPx(),
                            center = center
                        )
                    }
                }

                Surface(
                    onClick = { if (enabled) onToggleCapture() },
                    enabled = enabled,
                    shape = CircleShape,
                    color = if (isRecognizing) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else if (enabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    contentColor = if (isRecognizing) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else if (enabled) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    shadowElevation = if (isRecognizing) 8.dp else 4.dp,
                    modifier = Modifier
                        .size(128.dp)
                        .testTag("recognition_live_action_btn")
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(
                            imageVector = when {
                                isRecognizing -> Icons.Rounded.Stop
                                source == AudioRecognitionSource.MICROPHONE -> Icons.Rounded.Mic
                                else -> Icons.Rounded.SurroundSound
                            },
                            contentDescription = if (isRecognizing) "停止识别" else "开始识别",
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (isRecognizing) "点击停止" else "开始识曲",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 实时音柱可视化
            AnimatedVisibility(
                visible = isRecognizing,
                enter = fadeIn(tween(260, easing = FastOutSlowInEasing)) + expandVertically(tween(260, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(200, easing = FastOutSlowInEasing)) + shrinkVertically(tween(200, easing = FastOutSlowInEasing))
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    LiveWaveformBars(
                        bars = progress.waveformBars,
                        color = primaryColor,
                        modifier = Modifier
                            .fillMaxWidth(0.82f)
                            .height(42.dp)
                    )

                    LinearProgressIndicator(
                        progress = { (progress.elapsedSec / progress.maxDurationSec).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth(0.75f)
                            .height(6.dp)
                            .clip(CircleShape),
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )

                    Text(
                        text = "${"%.1f".format(progress.elapsedSec)}s / ${progress.maxDurationSec.toInt()}s",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = when {
                    isRecognizing -> progress.statusText
                    source == AudioRecognitionSource.INTERNAL_PLAYBACK && !isInternalSupported ->
                        "当前系统低于 Android 10，暂不支持设备内录"
                    source == AudioRecognitionSource.INTERNAL_PLAYBACK ->
                        "点击开始捕获设备内正在播放的音频"
                    else ->
                        "点击开始聆听周围环境播放的音乐"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun LiveWaveformBars(
    bars: List<Float>,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        if (bars.isEmpty()) return@Canvas
        val count = bars.size
        val slotWidth = size.width / count.toFloat()
        val barWidth = (slotWidth * 0.56f).coerceAtLeast(3f)
        val midY = size.height / 2f
        val maxHalfHeight = size.height * 0.46f

        for (i in 0 until count) {
            val amp = bars[i].coerceIn(0.08f, 1f)
            val halfH = max(4f, amp * maxHalfHeight)
            val x = i * slotWidth + slotWidth / 2f
            drawLine(
                color = color.copy(alpha = 0.45f + amp * 0.55f),
                start = Offset(x, midY - halfH),
                end = Offset(x, midY + halfH),
                strokeWidth = barWidth,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun MediaFileTrimCard(
    mediaInfo: TrimmedMediaInfo?,
    isInspecting: Boolean,
    isRecognizing: Boolean,
    statusText: String,
    trimStartMs: Long,
    trimEndMs: Long,
    isPreviewPlaying: Boolean,
    previewPositionMs: Long,
    onPickMedia: () -> Unit,
    onTrimRangeChanged: (Long, Long) -> Unit,
    onTogglePreview: () -> Unit,
    onRecognizeSegment: () -> Unit,
    onCancelRecognition: () -> Unit
) {
    val containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (isInspecting) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator()
                    Text(
                        text = "正在解析音视频轨道与波形...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (mediaInfo == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LibraryMusic,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    Text(
                        text = "从本地音频或视频文件中识曲",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "支持 MP3 / FLAC / WAV / M4A / OGG 及 MP4 / MKV / WebM 视频音轨，选定后可自由裁剪 15 秒内片段识别",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = onPickMedia,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.testTag("recognition_pick_media_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("选择音频或视频文件")
                    }
                }
            } else {
                val totalMs = mediaInfo.durationMs.coerceAtLeast(1L)
                val selectedLenMs = (trimEndMs - trimStartMs).coerceAtLeast(0L)
                val maxSelectableMs = min(AudioTrimRangeHelper.MAX_DURATION_MS, totalMs)
                val minSelectableMs = min(AudioTrimRangeHelper.MIN_DURATION_MS, totalMs)

                // 文件头部信息 + 更换文件
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (mediaInfo.isVideo) Icons.Rounded.Movie else Icons.Rounded.AudioFile,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = mediaInfo.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${if (mediaInfo.isVideo) "视频音轨" else "音频文件"} · 总时长 ${AudioTrimRangeHelper.formatTimestamp(totalMs, showTenths = false)} · ${mediaInfo.sampleRate / 1000}kHz",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = onPickMedia,
                        enabled = !isRecognizing
                    ) {
                        Text("更换")
                    }
                }

                // 区间时间信息条
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "起点 ${AudioTrimRangeHelper.formatTimestamp(trimStartMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f)
                    ) {
                        Text(
                            text = "已选 ${"%.1f".format(selectedLenMs / 1000f)}s / ≤15s",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    Text(
                        text = "终点 ${AudioTrimRangeHelper.formatTimestamp(trimEndMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // 交互式波形裁剪时间轴
                AudioTrimTimeline(
                    amplitudes = mediaInfo.waveformAmplitudes,
                    totalDurationMs = totalMs,
                    trimStartMs = trimStartMs,
                    trimEndMs = trimEndMs,
                    previewPositionMs = if (isPreviewPlaying) previewPositionMs else null,
                    enabled = !isRecognizing,
                    onTrimRangeChanged = onTrimRangeChanged,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(92.dp)
                        .testTag("recognition_trim_timeline")
                )

                Text(
                    text = "拖动左右手柄调整起止点，或按住高亮区域平移截取窗口（单次识别上限 15 秒）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // 长音视频精准微调控件：起始位置平移 + 裁剪时长滑块
                if (totalMs > minSelectableMs) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (totalMs > AudioTrimRangeHelper.MAX_DURATION_MS) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "起点微调",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.weight(1f))
                                listOf(-5_000L to "-5s", -1_000L to "-1s", 1_000L to "+1s", 5_000L to "+5s").forEach { (delta, label) ->
                                    FilledTonalButton(
                                        onClick = {
                                            val (s, e) = AudioTrimRangeHelper.shiftWindow(
                                                currentStartMs = trimStartMs,
                                                currentEndMs = trimEndMs,
                                                deltaMs = delta,
                                                totalDurationMs = totalMs
                                            )
                                            onTrimRangeChanged(s, e)
                                        },
                                        enabled = !isRecognizing,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                        modifier = Modifier.height(30.dp),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text(label, fontSize = 11.sp)
                                    }
                                }
                            }
                        }

                        if (maxSelectableMs > minSelectableMs) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "截取时长",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Slider(
                                    value = selectedLenMs.toFloat().coerceIn(minSelectableMs.toFloat(), maxSelectableMs.toFloat()),
                                    onValueChange = { newLen ->
                                        val (s, e) = AudioTrimRangeHelper.setWindowDuration(
                                            currentStartMs = trimStartMs,
                                            desiredDurationMs = newLen.roundToLong(),
                                            totalDurationMs = totalMs
                                        )
                                        onTrimRangeChanged(s, e)
                                    },
                                    enabled = !isRecognizing,
                                    valueRange = minSelectableMs.toFloat()..maxSelectableMs.toFloat(),
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${"%.1f".format(selectedLenMs / 1000f)}s",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.width(38.dp),
                                    textAlign = TextAlign.End
                                )
                            }
                        }
                    }
                }

                // 底部操作按钮：试听片段 + 开始识别
                if (isRecognizing) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.5.dp
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onCancelRecognition) {
                            Text("取消")
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        FilledTonalButton(
                            onClick = onTogglePreview,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("recognition_preview_trim_btn")
                        ) {
                            Icon(
                                imageVector = if (isPreviewPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isPreviewPlaying) "暂停试听" else "试听片段")
                        }

                        Button(
                            onClick = onRecognizeSegment,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .weight(1.25f)
                                .height(48.dp)
                                .testTag("recognition_submit_trim_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("识别当前片段")
                        }
                    }
                }
            }
        }
    }
}

/**
 * 可交互音频波形区间裁剪时间轴（强制区间长度 <= 15 秒）。
 */
@Composable
private fun AudioTrimTimeline(
    amplitudes: List<Float>,
    totalDurationMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
    previewPositionMs: Long?,
    enabled: Boolean,
    onTrimRangeChanged: (Long, Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val inactiveBar = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)
    val trackBg = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
    val scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f)
    val playheadColor = MaterialTheme.colorScheme.tertiary

    val density = LocalDensity.current
    val handleTouchSlopPx = with(density) { 26.dp.toPx() }
    val handleWidthPx = with(density) { 10.dp.toPx() }

    val latestStart by rememberUpdatedState(trimStartMs)
    val latestEnd by rememberUpdatedState(trimEndMs)
    val latestTotal by rememberUpdatedState(totalDurationMs.coerceAtLeast(1L))
    val latestOnChanged by rememberUpdatedState(onTrimRangeChanged)

    var dragTarget by remember { mutableStateOf(TrimDragTarget.NONE) }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(trackBg)
            .pointerInput(enabled, totalDurationMs) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val width = size.width.toFloat().coerceAtLeast(1f)
                    val tapMs = ((offset.x / width).coerceIn(0f, 1f) * latestTotal).roundToLong()
                    val halfWin = (latestEnd - latestStart) / 2L
                    val desiredStart = tapMs - halfWin
                    val delta = desiredStart - latestStart
                    val (s, e) = AudioTrimRangeHelper.shiftWindow(
                        currentStartMs = latestStart,
                        currentEndMs = latestEnd,
                        deltaMs = delta,
                        totalDurationMs = latestTotal
                    )
                    latestOnChanged(s, e)
                }
            }
            .pointerInput(enabled, totalDurationMs) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { startOffset ->
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val startX = (latestStart.toFloat() / latestTotal.toFloat()) * width
                        val endX = (latestEnd.toFloat() / latestTotal.toFloat()) * width
                        val distStart = abs(startOffset.x - startX)
                        val distEnd = abs(startOffset.x - endX)

                        dragTarget = when {
                            distStart <= handleTouchSlopPx && distStart <= distEnd -> TrimDragTarget.START
                            distEnd <= handleTouchSlopPx -> TrimDragTarget.END
                            startOffset.x in startX..endX -> TrimDragTarget.WINDOW
                            else -> TrimDragTarget.WINDOW
                        }
                    },
                    onDragEnd = { dragTarget = TrimDragTarget.NONE },
                    onDragCancel = { dragTarget = TrimDragTarget.NONE },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val deltaMs = ((dragAmount / width) * latestTotal).roundToLong()
                        if (deltaMs == 0L) return@detectHorizontalDragGestures

                        val (newS, newE) = when (dragTarget) {
                            TrimDragTarget.START -> AudioTrimRangeHelper.adjustStart(
                                newStartMs = latestStart + deltaMs,
                                currentEndMs = latestEnd,
                                totalDurationMs = latestTotal
                            )
                            TrimDragTarget.END -> AudioTrimRangeHelper.adjustEnd(
                                currentStartMs = latestStart,
                                newEndMs = latestEnd + deltaMs,
                                totalDurationMs = latestTotal
                            )
                            TrimDragTarget.WINDOW -> AudioTrimRangeHelper.shiftWindow(
                                currentStartMs = latestStart,
                                currentEndMs = latestEnd,
                                deltaMs = deltaMs,
                                totalDurationMs = latestTotal
                            )
                            TrimDragTarget.NONE -> latestStart to latestEnd
                        }
                        latestOnChanged(newS, newE)
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val total = totalDurationMs.coerceAtLeast(1L).toFloat()
            val rawStartX = (trimStartMs.toFloat() / total).coerceIn(0f, 1f) * w
            val rawEndX = (trimEndMs.toFloat() / total).coerceIn(0f, 1f) * w
            // 视觉上保证窗口至少有一定最小宽度，防止超长视频中左右手柄重叠难以触控
            val minVisualSpan = handleWidthPx * 2.4f
            val centerVisual = (rawStartX + rawEndX) / 2f
            val startX: Float
            val endX: Float
            if (rawEndX - rawStartX < minVisualSpan) {
                startX = (centerVisual - minVisualSpan / 2f).coerceIn(0f, (w - minVisualSpan).coerceAtLeast(0f))
                endX = (startX + minVisualSpan).coerceAtMost(w)
            } else {
                startX = rawStartX
                endX = rawEndX
            }

            // 1. 绘制完整波形柱
            val bars = if (amplitudes.isNotEmpty()) amplitudes else List(64) { 0.35f }
            val slotW = w / bars.size.toFloat()
            val barW = (slotW * 0.58f).coerceAtLeast(2f)
            val midY = h / 2f
            val maxHalfH = h * 0.38f

            for (i in bars.indices) {
                val x = i * slotW + slotW / 2f
                val amp = bars[i].coerceIn(0.08f, 1f)
                val halfH = max(3f, amp * maxHalfH)
                val inSelection = x in startX..endX
                drawLine(
                    color = if (inSelection) primary else inactiveBar,
                    start = Offset(x, midY - halfH),
                    end = Offset(x, midY + halfH),
                    strokeWidth = barW,
                    cap = StrokeCap.Round
                )
            }

            // 2. 选中区间外的暗色遮罩
            if (startX > 0f) {
                drawRect(
                    color = scrimColor,
                    topLeft = Offset.Zero,
                    size = Size(startX, h)
                )
            }
            if (endX < w) {
                drawRect(
                    color = scrimColor,
                    topLeft = Offset(endX, 0f),
                    size = Size(w - endX, h)
                )
            }

            // 3. 高亮选中窗口底色与上下边框
            val selW = (endX - startX).coerceAtLeast(2f)
            drawRect(
                color = primary.copy(alpha = 0.14f),
                topLeft = Offset(startX, 0f),
                size = Size(selW, h)
            )
            val borderStroke = 2.5.dp.toPx()
            drawLine(
                color = primary,
                start = Offset(startX, borderStroke / 2f),
                end = Offset(endX, borderStroke / 2f),
                strokeWidth = borderStroke
            )
            drawLine(
                color = primary,
                start = Offset(startX, h - borderStroke / 2f),
                end = Offset(endX, h - borderStroke / 2f),
                strokeWidth = borderStroke
            )

            // 4. 左右手柄条
            val leftHandleX = startX.coerceIn(0f, (w - handleWidthPx).coerceAtLeast(0f))
            val rightHandleX = (endX - handleWidthPx).coerceIn(0f, (w - handleWidthPx).coerceAtLeast(0f))
            val handleCorner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            drawRoundRect(
                color = primary,
                topLeft = Offset(leftHandleX, 0f),
                size = Size(handleWidthPx, h),
                cornerRadius = handleCorner
            )
            drawRoundRect(
                color = primary,
                topLeft = Offset(rightHandleX, 0f),
                size = Size(handleWidthPx, h),
                cornerRadius = handleCorner
            )
            // 手柄中间白色抓握短线
            val gripHalfH = h * 0.16f
            val gripW = 2.dp.toPx()
            drawLine(
                color = onPrimary,
                start = Offset(leftHandleX + handleWidthPx / 2f, midY - gripHalfH),
                end = Offset(leftHandleX + handleWidthPx / 2f, midY + gripHalfH),
                strokeWidth = gripW,
                cap = StrokeCap.Round
            )
            drawLine(
                color = onPrimary,
                start = Offset(rightHandleX + handleWidthPx / 2f, midY - gripHalfH),
                end = Offset(rightHandleX + handleWidthPx / 2f, midY + gripHalfH),
                strokeWidth = gripW,
                cap = StrokeCap.Round
            )

            // 5. 试听播放指示线
            if (previewPositionMs != null) {
                val playX = (previewPositionMs.toFloat() / total).coerceIn(0f, 1f) * w
                drawLine(
                    color = playheadColor,
                    start = Offset(playX, 0f),
                    end = Offset(playX, h),
                    strokeWidth = 2.5.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

@Composable
private fun RecognizedBestMatchCard(
    match: RecognizedSongMatch,
    isLocalMatch: Boolean,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onSearchInApp: () -> Unit,
    onMoreActions: () -> Unit
) {
    val song = match.song
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("recognition_best_match_card"),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    if (!song.coverUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = song.coverUrl,
                            contentDescription = song.displayTitle,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            modifier = Modifier.size(34.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = song.displayTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = song.artist.ifBlank { "未知歌手" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (song.album.isNotBlank()) {
                        Text(
                            text = "专辑 · ${song.album}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        if (match.startTimeMs > 0L) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = "匹配于 ${AudioTrimRangeHelper.formatTimestamp(match.startTimeMs, showTenths = false)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        if (isLocalMatch) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.tertiaryContainer
                            ) {
                                Text(
                                    text = "本地曲库已有",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }

                IconButton(onClick = onMoreActions) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "更多操作",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onPlay,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1.2f)
                        .height(44.dp)
                ) {
                    Icon(
                        imageVector = if (isCurrentTrack && isPlaying) Icons.Rounded.GraphicEq else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isCurrentTrack && isPlaying) "正在播放" else "立即播放")
                }

                FilledTonalButton(
                    onClick = onSearchInApp,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("搜索该曲")
                }
            }
        }
    }
}

@Composable
private fun RecognitionPrivacyHintCard(source: AudioRecognitionSource) {
    val (icon: ImageVector, title: String, detail: String) = when (source) {
        AudioRecognitionSource.MICROPHONE -> Triple(
            Icons.Rounded.PrivacyTip,
            "隐私与识曲说明",
            "环境音仅在内存中实时提取匿名声纹特征，不会将录音保存到本地或上传原始音频；支持 3~15 秒渐进式比对，命中即停。"
        )
        AudioRecognitionSource.INTERNAL_PLAYBACK -> Triple(
            Icons.Rounded.SurroundSound,
            "设备内录说明",
            "基于 Android 10+ AudioPlaybackCapture 直接捕获其他应用正在播放的音频，无需扬声器外放；受系统策略限制，部分明确禁止内录的应用可能无法捕获。"
        )
        AudioRecognitionSource.MEDIA_FILE -> Triple(
            Icons.Rounded.ContentCut,
            "文件裁剪说明",
            "可选择本地音频或视频文件并自由裁剪至 15 秒以内片段进行识别。"
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(20.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
