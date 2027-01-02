package Akari.NCM.player.ui.screen

import Akari.NCM.player.api.AvailableSongQuality
import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AudioQualityBadge
import Akari.NCM.player.core.AudioQualityClassifier
import Akari.NCM.player.core.LyricLine
import Akari.NCM.player.core.LyricSource
import Akari.NCM.player.core.NcmArtistBrief
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlayerController
import Akari.NCM.player.core.PlayerState
import Akari.NCM.player.core.PlaylistSourceType
import Akari.NCM.player.core.QualityLevel
import Akari.NCM.player.core.RepeatMode
import Akari.NCM.player.core.VipTier
import Akari.NCM.player.core.extractArtistCandidates
import Akari.NCM.player.data.AudioDownloadManager
import Akari.NCM.player.data.AutoDownloadTriggerResult
import Akari.NCM.player.data.CoverImageHelper
import Akari.NCM.player.data.DownloadStatus
import Akari.NCM.player.data.DownloadTaskState
import Akari.NCM.player.data.LyricResult
import Akari.NCM.player.data.LyricsManager
import Akari.NCM.player.data.PlaylistManager
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.data.UsbAttenuationMatchMode
import Akari.NCM.player.data.UserSessionManager
import android.widget.Toast
import Akari.NCM.player.ui.component.AdaptiveButtonGroup
import Akari.NCM.player.ui.component.AdaptiveButtonSpec
import Akari.NCM.player.ui.component.DownloadQualitySelectionDialog
import Akari.NCM.player.ui.component.ExpressiveButtonStyle
import Akari.NCM.player.ui.component.DrawerPullHandle
import Akari.NCM.player.ui.component.PlaybackQualitySelectionDialog
import Akari.NCM.player.data.DynamicBgFillMode
import Akari.NCM.player.data.PlayerBackgroundMode
import Akari.NCM.player.player.floating.FloatingLyricController
import Akari.NCM.player.player.video.PlayerDynamicBgController
import Akari.NCM.player.player.video.PlayerVisualMode
import Akari.NCM.player.player.video.resolvePlayerVisualMode
import Akari.NCM.player.player.video.shouldShowTopCanvasToggle
import Akari.NCM.player.ui.component.PlayerBackgroundLayer
import Akari.NCM.player.ui.component.applyDynamicBgMatrix
import Akari.NCM.player.ui.mv.MvPlayerActivity
import android.view.TextureView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import Akari.NCM.player.ui.component.PortraitPullDownDrawerOverlay
import Akari.NCM.player.ui.component.PREDICTIVE_BACK_COMMIT_DURATION_MS
import Akari.NCM.player.ui.component.PredictiveBackEasing
import Akari.NCM.player.ui.component.SaltLandscapePlayQueueSheet
import Akari.NCM.player.ui.component.SaltPlayQueueView
import Akari.NCM.player.ui.component.WordByWordLyricView
import Akari.NCM.player.ui.component.predictiveBackForeground
import Akari.NCM.player.ui.component.rememberDrawerNestedScrollConnection
import Akari.NCM.player.ui.component.rememberPlayerCoverPalette
import Akari.NCM.player.ui.component.rememberPredictiveBackState
import Akari.NCM.player.ui.component.rememberPullDownDrawerState
import Akari.NCM.player.ui.component.AmeGlasmioCapsuleContainer
import Akari.NCM.player.ui.component.AmeGlasmioControlSurface
import Akari.NCM.player.ui.component.AmeGlasmioPlayerBackdrop
import Akari.NCM.player.ui.component.AmeSlider
import Akari.NCM.player.ui.component.AmeSwitch
import Akari.NCM.player.ui.component.rememberSmoothPosition
import Akari.NCM.player.ui.theme.LocalGlasmioEnabled
import Akari.NCM.player.ui.theme.LocalSystemBarAppearanceController
import Akari.NCM.player.ui.theme.PlayerExpressivePalette
import Akari.NCM.player.ui.theme.ensureContrast
import Akari.NCM.player.ui.theme.ensureContrastAcross
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import com.kyant.capsule.ContinuousRoundedRectangle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.core.view.WindowCompat
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Size
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

// 插值工具
private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t.coerceIn(0f, 1f)
private val EaseInOut = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

@SuppressLint("DefaultLocale")
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PlayerScreen(
    playerState: PlayerState,
    playerController: PlayerController,
    ncmApi: NcmApi,
    playlistManager: PlaylistManager? = null,
    sessionManager: UserSessionManager? = null,
    audioDownloadManager: AudioDownloadManager? = null,
    onRequestDownload: ((PlayableMedia.Online) -> Unit)? = null,
    availableQualitiesProvider: (suspend (PlayableMedia.Online) -> List<AvailableSongQuality>)? = null,
    onBackClick: () -> Unit,
    onAddToPlaylistClick: () -> Unit,
    onToggleQueueClick: () -> Unit,
    onNavigateToArtist: ((NcmArtistBrief) -> Unit)? = null,
    onNavigateToAlbum: ((albumId: Long, albumName: String, artistName: String, coverUrl: String?) -> Unit)? = null,
    sharedCoverPalette: Triple<PlayableMedia?, PlayerExpressivePalette, Boolean>? = null,
    isSystemBarOverrideActive: Boolean = true,
    dynamicBgController: PlayerDynamicBgController? = null,
    floatingLyricController: FloatingLyricController? = null,
    eqStateOverride: Akari.NCM.player.core.eq.EqState? = null,
    eqCallbacksOverride: Akari.NCM.player.ui.component.ParametricEqCallbacks? = null,
    onOpenRelatedPlaylist: ((Akari.NCM.player.core.OnlinePlaylistTarget) -> Unit)? = null
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val effectivePlaylistManager = playlistManager ?: remember(context) { PlaylistManager(context) }
    val effectiveSessionManager = sessionManager ?: remember(context) { UserSessionManager(context) }
    val effectiveDownloadManager = audioDownloadManager ?: remember(context, ncmApi, effectiveSessionManager, effectivePlaylistManager) {
        AudioDownloadManager(context, ncmApi, effectiveSessionManager, effectivePlaylistManager)
    }
    var localPendingDownloadSong by remember { mutableStateOf<PlayableMedia.Online?>(null) }
    val requestDownload: (PlayableMedia.Online) -> Unit = { song ->
        if (onRequestDownload != null) {
            onRequestDownload(song)
        } else {
            localPendingDownloadSong = song
        }
    }
    val rawTrack by playerState.currentMedia.collectAsState()
    val (activeTrack, palette, blurCoverBg) = sharedCoverPalette ?: rememberPlayerCoverPalette(rawTrack)

    // 根据播放页面状态栏与导航栏背后的真实背景明暗同步系统栏图标颜色，避免被主题层覆盖或退出时误还原
    val systemBarController = LocalSystemBarAppearanceController.current
    val view = LocalView.current
    if (!view.isInEditMode) {
        if (systemBarController != null) {
            DisposableEffect(systemBarController) {
                onDispose {
                    systemBarController.clearOverride("player_screen")
                }
            }
            SideEffect {
                if (isSystemBarOverrideActive) {
                    systemBarController.setOverride(
                        key = "player_screen",
                        isLightStatusBars = palette.isLightStatusBarBackground,
                        isLightNavigationBars = palette.isLightNavigationBarBackground
                    )
                } else {
                    systemBarController.clearOverride("player_screen")
                }
            }
        } else if (isSystemBarOverrideActive) {
            SideEffect {
                val window = (view.context as? Activity)?.window ?: return@SideEffect
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = palette.isLightStatusBarBackground
                insetsController.isAppearanceLightNavigationBars = palette.isLightNavigationBarBackground
            }
        }
    }

    val coverUrl = activeTrack?.coverUrl
    val playerBackgroundMode by ThemePrefs.playerBackgroundModeFlow.collectAsState()
    val dynamicBgFillMode by ThemePrefs.dynamicBgFillModeFlow.collectAsState()
    val dynamicBgSourcePriority by ThemePrefs.dynamicBgSourcePriorityFlow.collectAsState()
    val dynamicBgAllowCellular by ThemePrefs.dynamicBgAllowCellularFlow.collectAsState()
    val bgResSeparated by effectiveSessionManager.bgVideoResolutionSeparatedState.collectAsState()
    val bgResValue by effectiveSessionManager.bgVideoResolutionState.collectAsState()
    val mvResValue by effectiveSessionManager.mvResolutionState.collectAsState()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, dynamicBgController, floatingLyricController) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    dynamicBgController?.setPlayerScreenVisible(true)
                    floatingLyricController?.setPlayerScreenVisible(true)
                }
                Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_PAUSE -> {
                    dynamicBgController?.setPlayerScreenVisible(false)
                    floatingLyricController?.setPlayerScreenVisible(false)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            dynamicBgController?.setPlayerScreenVisible(true)
            floatingLyricController?.setPlayerScreenVisible(true)
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            dynamicBgController?.exitInlineMv()
            dynamicBgController?.setPlayerScreenVisible(false)
            floatingLyricController?.setPlayerScreenVisible(false)
        }
    }

    var showPlayQueuePage by remember { mutableStateOf(false) }
    var showQuickFunctionsPage by remember { mutableStateOf(false) }
    var expandListenTogetherOnQuickOpen by remember { mutableStateOf(false) }
    var showPlaybackQualityDialog by remember { mutableStateOf(false) }
    var showFullScreenCover by remember { mutableStateOf(false) }

    LaunchedEffect(showQuickFunctionsPage) {
        if (!showQuickFunctionsPage) {
            expandListenTogetherOnQuickOpen = false
        }
    }

    LaunchedEffect(activeTrack?.id, coverUrl) {
        if (coverUrl.isNullOrBlank()) {
            showFullScreenCover = false
        }
    }
    LaunchedEffect(showPlayQueuePage, showQuickFunctionsPage) {
        if (showPlayQueuePage || showQuickFunctionsPage) {
            showFullScreenCover = false
        }
    }

    val isUsbExclusiveMode by playerState.isUsbExclusiveMode.collectAsState()
    val connectedUsbDeviceName by playerState.connectedUsbDeviceName.collectAsState()
    val usbUacVersion by playerState.usbUacVersion.collectAsState()
    val usbDeviceDetails by playerState.usbDeviceDetails.collectAsState()
    val loudnessState by playerState.loudnessState.collectAsState()
    val eqStateFromPlayer by playerState.eqState.collectAsState()
    val effectiveEqState = eqStateOverride ?: eqStateFromPlayer
    val listenTogetherState by playerState.listenTogetherState.collectAsState()
    val listenTogetherCallbacks = remember(playerController) {
        playerController.listenTogetherCallbacks()
    }
    val effectiveEqCallbacks = eqCallbacksOverride ?: remember(playerController) {
        Akari.NCM.player.ui.component.ParametricEqCallbacks(
            onSetEnabled = { playerController.setEqEnabled(it) },
            onSetMode = { playerController.setEqMode(it) },
            onSetManualEqStyle = { playerController.setManualEqStyle(it) },
            onUpdateManualBands = { playerController.updateManualEqBands(it) },
            onUpdateGraphicEqGains = { playerController.updateGraphicEqGains(it) },
            onConvertGraphicToParametric = { playerController.convertGraphicEqToParametric() },
            onSetAutoPreamp = { playerController.setEqAutoPreamp(it) },
            onSetPreampOffsetDb = { playerController.setEqPreampOffsetDb(it) },
            onSetManualPreampDb = { playerController.setEqManualPreampDb(it) },
            onSelectHeadphoneA = { playerController.selectOpraHeadphoneA(it) },
            onSelectHeadphoneB = { playerController.selectOpraHeadphoneB(it) },
            onSaveUserPreset = { playerController.saveUserEqPreset(it) },
            onApplyUserPreset = { playerController.applyUserEqPreset(it) },
            onDeleteUserPreset = { playerController.deleteUserEqPreset(it) },
            onSetRememberPerOutputDevice = { playerController.setEqRememberPerOutputDevice(it) },
            onSetPreferUsbHardwareVolume = { playerController.setUsbPreferHardwareVolume(it) },
            onSetCatalogSource = { playerController.setEqCatalogSource(it) },
            onSetSquigTargetCurve = { playerController.setSquigTargetCurve(it) },
            onRefreshOpraCatalog = { playerController.refreshOpraCatalog(forceRefresh = true) },
            onEnsureOpraCatalog = { playerController.refreshOpraCatalog(forceRefresh = false) }
        )
    }
    var showParametricEqSheet by remember { mutableStateOf(false) }
    var showSongWikiSheet by remember { mutableStateOf(false) }
    var showSongCommentSheet by remember { mutableStateOf(false) }
    val audioFormatInfo by playerState.audioFormatInfo.collectAsState()
    val playlistSourceType by playerState.playlistSourceType.collectAsState()

    val downloadedTracksForQuality by effectiveDownloadManager.downloadedTracks.collectAsState()
    val matchedDownloadRecord = remember(activeTrack, downloadedTracksForQuality) {
        when (val track = activeTrack) {
            is PlayableMedia.Online -> downloadedTracksForQuality.firstOrNull { it.songId == track.id }
            is PlayableMedia.LocalNcm -> downloadedTracksForQuality.firstOrNull {
                it.uri == track.uri || (track.id.isNotBlank() && it.songId == track.id)
            }
            null -> null
        }
    }
    val candidateNcmSongId = remember(activeTrack, playlistSourceType, matchedDownloadRecord) {
        AudioQualityClassifier.extractValidNcmSongId(
            media = activeTrack,
            playlistSourceType = playlistSourceType,
            downloadedSongId = matchedDownloadRecord?.songId
        )
    }
    val wikiOrCommentSongId = remember(activeTrack, candidateNcmSongId) {
        if (activeTrack is PlayableMedia.Online && activeTrack.isCloudUnmatched) {
            null
        } else {
            Akari.NCM.player.core.wiki.resolveNeteaseSongIdForWikiOrComments(activeTrack)
                ?: candidateNcmSongId?.toLongOrNull()?.takeIf { it > 0L }
        }
    }

    LaunchedEffect(
        activeTrack?.id,
        candidateNcmSongId,
        playlistSourceType,
        playerBackgroundMode,
        dynamicBgSourcePriority,
        dynamicBgAllowCellular,
        bgResSeparated,
        bgResValue,
        mvResValue
    ) {
        dynamicBgController?.onTrackOrSettingsChanged(activeTrack, resolvedSongId = candidateNcmSongId)
    }

    var resolvedMvId by remember(activeTrack?.id, candidateNcmSongId) {
        mutableStateOf((activeTrack as? PlayableMedia.Online)?.mvId ?: 0L)
    }
    LaunchedEffect(activeTrack?.id, candidateNcmSongId) {
        val knownMvId = (activeTrack as? PlayableMedia.Online)?.mvId ?: 0L
        if (knownMvId > 0L) {
            resolvedMvId = knownMvId
        } else if (!candidateNcmSongId.isNullOrBlank()) {
            resolvedMvId = withContext(Dispatchers.IO) {
                ncmApi.resolveMvIdForSong(candidateNcmSongId)
            }
        } else {
            resolvedMvId = 0L
        }
    }
    val candidateControlSong = remember(activeTrack, candidateNcmSongId) {
        val validId = candidateNcmSongId ?: return@remember null
        when (val track = activeTrack) {
            is PlayableMedia.Online -> track
            is PlayableMedia.LocalNcm -> PlayableMedia.Online(
                id = validId,
                title = track.title,
                artist = track.artist,
                album = track.album,
                coverUrl = track.coverUrl,
                durationMs = track.durationMs
            )
            null -> null
        }
    }
    var cloudAvailableQualities by remember(activeTrack) {
        mutableStateOf<List<AvailableSongQuality>?>(null)
    }
    LaunchedEffect(activeTrack, candidateControlSong, availableQualitiesProvider) {
        val target = candidateControlSong
        if (target == null || activeTrack !is PlayableMedia.LocalNcm) {
            cloudAvailableQualities = null
            return@LaunchedEffect
        }
        val fetched = runCatching {
            availableQualitiesProvider?.invoke(target)
                ?: ncmApi.getAvailableSongQualities(target.id)
        }.getOrDefault(emptyList())
        cloudAvailableQualities = fetched
    }
    val qualityControlTargetSong = remember(activeTrack, candidateControlSong, cloudAvailableQualities) {
        val target = candidateControlSong ?: return@remember null
        when (activeTrack) {
            is PlayableMedia.Online -> target
            is PlayableMedia.LocalNcm -> {
                if (!cloudAvailableQualities.isNullOrEmpty()) target else null
            }
            null -> null
        }
    }
    val matchedQualityBadge = remember(
        activeTrack,
        audioFormatInfo,
        cloudAvailableQualities,
        matchedDownloadRecord
    ) {
        when (val track = activeTrack) {
            is PlayableMedia.Online -> AudioQualityClassifier.classify(track, audioFormatInfo)
            is PlayableMedia.LocalNcm -> {
                val cloudList = cloudAvailableQualities
                if (!cloudList.isNullOrEmpty()) {
                    AudioQualityClassifier.matchCloudQuality(
                        formatInfo = audioFormatInfo,
                        availableQualities = cloudList,
                        fallbackFormat = track.format,
                        uriOrName = track.uri
                    ) ?: matchedDownloadRecord?.let { rec ->
                        AudioQualityClassifier.fromOnlineLevel(rec.actualQualityLevel)
                    }
                } else {
                    null
                }
            }
            null -> null
        }
    }
    LaunchedEffect(qualityControlTargetSong) {
        if (qualityControlTargetSong == null) {
            showPlaybackQualityDialog = false
        }
    }

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
        configuration.screenWidthDp > configuration.screenHeightDp

    val isCanvasBgEnabled = playerBackgroundMode == PlayerBackgroundMode.DYNAMIC_VIDEO
    var lastNonDynamicBlurPref by remember {
        mutableStateOf(
            if (playerBackgroundMode == PlayerBackgroundMode.DYNAMIC_VIDEO) true
            else playerBackgroundMode == PlayerBackgroundMode.BLUR_COVER
        )
    }
    LaunchedEffect(playerBackgroundMode) {
        if (playerBackgroundMode != PlayerBackgroundMode.DYNAMIC_VIDEO) {
            lastNonDynamicBlurPref = playerBackgroundMode == PlayerBackgroundMode.BLUR_COVER
        }
    }
    val onToggleCanvasBg: () -> Unit = {
        if (playerBackgroundMode == PlayerBackgroundMode.DYNAMIC_VIDEO) {
            ThemePrefs.playerBackgroundMode = if (lastNonDynamicBlurPref) {
                PlayerBackgroundMode.BLUR_COVER
            } else {
                PlayerBackgroundMode.SOLID_THEME
            }
        } else {
            lastNonDynamicBlurPref = playerBackgroundMode == PlayerBackgroundMode.BLUR_COVER
            ThemePrefs.playerBackgroundMode = PlayerBackgroundMode.DYNAMIC_VIDEO
        }
    }

    var isInlineMvRequested by remember { mutableStateOf(false) }
    val controllerDynamicState = dynamicBgController?.uiState?.collectAsState()?.value
    var wasControllerInlineActive by remember { mutableStateOf(false) }
    val controllerInlineActive = controllerDynamicState?.isInlineMvActive == true
    LaunchedEffect(controllerInlineActive) {
        if (wasControllerInlineActive && !controllerInlineActive && isInlineMvRequested) {
            isInlineMvRequested = false
        }
        wasControllerInlineActive = controllerInlineActive
    }
    LaunchedEffect(isLandscape) {
        if (isLandscape && isInlineMvRequested) {
            isInlineMvRequested = false
            dynamicBgController?.exitInlineMv()
        }
    }

    val openMvActivity: (Boolean) -> Unit = { startLandscape ->
        val mvId = resolvedMvId
        val track = activeTrack
        if (mvId > 0L && track != null) {
            val resumePos = dynamicBgController?.currentInlineMvPositionMs()
                ?: playerState.currentPositionMs.value
            context.startActivity(
                MvPlayerActivity.createIntent(
                    context = context,
                    mvId = mvId,
                    title = track.title,
                    artist = track.artist,
                    initialPositionMs = resumePos,
                    startLandscape = startLandscape
                )
            )
        }
    }
    val enterInlineMv: () -> Unit = {
        val mvId = resolvedMvId
        if (mvId > 0L) {
            if (dynamicBgController != null && !isLandscape) {
                isInlineMvRequested = true
                dynamicBgController.enterInlineMv(
                    mvId = mvId,
                    songId = candidateNcmSongId,
                    initialPositionMs = playerState.currentPositionMs.value
                )
            } else {
                openMvActivity(false)
            }
        }
    }
    val exitInlineMv: () -> Unit = {
        isInlineMvRequested = false
        dynamicBgController?.exitInlineMv()
    }

    val queueDrawerState = rememberPullDownDrawerState(
        isOpen = showPlayQueuePage,
        isLandscape = isLandscape,
        backEnabled = showPlayQueuePage,
        label = "QueueParallaxProgress",
        onDismiss = { showPlayQueuePage = false }
    )
    val quickFunctionsDrawerState = rememberPullDownDrawerState(
        isOpen = showQuickFunctionsPage,
        isLandscape = isLandscape,
        backEnabled = showQuickFunctionsPage && !showPlayQueuePage,
        label = "QuickFunctionsParallaxProgress",
        onDismiss = { showQuickFunctionsPage = false }
    )

    val effectiveOverlayProgress = maxOf(
        queueDrawerState.effectiveProgress,
        quickFunctionsDrawerState.effectiveProgress
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.effectiveBackgroundColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {}
    ) {
        // ── 1. 全局背景层：队列/快捷功能抽屉展开时的底层模糊/纯色背景 ──
        PlayerBackgroundLayer(
            coverUrl = coverUrl,
            blurCoverBg = blurCoverBg,
            palette = palette
        )

        // ── 2. 主播放界面（带有 3D 视差推退与微缩放效果）────────
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val scale = lerpF(1.0f, 0.92f, effectiveOverlayProgress)
                    val translateY = lerpF(0f, -32.dp.toPx(), effectiveOverlayProgress)
                    val alphaVal = lerpF(1.0f, 0.45f, effectiveOverlayProgress)

                    scaleX = scale
                    scaleY = scale
                    translationY = translateY
                    alpha = alphaVal
                }
                .clip(RoundedCornerShape(with(density) { lerpF(0f, 24f, effectiveOverlayProgress).toDp() }))
        ) {
            PlayerMainContentView(
                playerState = playerState,
                playerController = playerController,
                displayedTrack = activeTrack,
                ncmApi = ncmApi,
                playlistManager = effectivePlaylistManager,
                audioDownloadManager = effectiveDownloadManager,
                palette = palette,
                blurCoverBg = blurCoverBg,
                dynamicBgController = dynamicBgController,
                playerBackgroundMode = playerBackgroundMode,
                dynamicBgFillMode = dynamicBgFillMode,
                isInlineMvMode = isInlineMvRequested,
                onToggleCanvasBg = onToggleCanvasBg,
                onEnterInlineMv = enterInlineMv,
                onExitInlineMv = exitInlineMv,
                onOpenFullscreenMv = { openMvActivity(true) },
                isQueueOpen = showPlayQueuePage || showQuickFunctionsPage || showFullScreenCover,
                matchedQualityBadge = matchedQualityBadge,
                canControlQuality = qualityControlTargetSong != null,
                onQualityBadgeClick = {
                    if (qualityControlTargetSong != null) {
                        showPlaybackQualityDialog = true
                    }
                },
                activeMvId = resolvedMvId,
                onWatchMvClick = {
                    if (!isLandscape && dynamicBgController != null) {
                        if (isInlineMvRequested) exitInlineMv() else enterInlineMv()
                    } else {
                        openMvActivity(false)
                    }
                },
                onBackClick = onBackClick,
                onOpenQueueClick = { showPlayQueuePage = true },
                onOpenQuickFunctionsClick = {
                    expandListenTogetherOnQuickOpen = false
                    showQuickFunctionsPage = true
                },
                onOpenListenTogetherClick = {
                    expandListenTogetherOnQuickOpen = true
                    showQuickFunctionsPage = true
                },
                canOpenComments = wikiOrCommentSongId != null,
                onOpenCommentsClick = {
                    if (wikiOrCommentSongId != null) {
                        showSongCommentSheet = true
                    }
                },
                listenTogetherState = listenTogetherState,
                onLongPressCover = {
                    if (!showPlayQueuePage && !showQuickFunctionsPage && !coverUrl.isNullOrBlank()) {
                        showFullScreenCover = true
                    }
                },
                onNavigateToArtist = onNavigateToArtist,
                onNavigateToAlbum = onNavigateToAlbum
            )
        }

        // ── 3. 播放队列抽屉视图 ───────────────────────────
        if (isLandscape && showPlayQueuePage) {
            SaltLandscapePlayQueueSheet(
                playerState = playerState,
                playerController = playerController,
                palette = palette,
                onDismiss = { showPlayQueuePage = false }
            )
        }

        PortraitPullDownDrawerOverlay(
            visible = !isLandscape && showPlayQueuePage,
            drawerState = queueDrawerState,
            sheetTestTag = "play_queue_sheet",
            systemBarPalette = palette,
            systemBarOverrideKey = "player_queue_drawer"
        ) {
            SaltPlayQueueView(
                playerState = playerState,
                playerController = playerController,
                displayedTrack = activeTrack,
                palette = palette,
                blurCoverBg = blurCoverBg,
                pullHintText = "下滑此处返回播放界面",
                pullHandleTestTag = "play_queue_pull_handle",
                currentPullOffsetPx = { queueDrawerState.pullOffsetPx.value },
                onPullDelta = queueDrawerState.onPullDelta,
                onPullSettle = queueDrawerState.onPullSettle,
                onDismiss = { showPlayQueuePage = false }
            )
        }

        // ── 4. 快捷功能抽屉视图（与播放列表统一样式，内联二级菜单展开）───────────────────────
        if (isLandscape && showQuickFunctionsPage) {
            ModalBottomSheet(
                onDismissRequest = { showQuickFunctionsPage = false },
                containerColor = palette.cardSurfaceColor,
                contentColor = palette.primaryTextColor,
                contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
            ) {
                Akari.NCM.player.ui.theme.EdgeToEdgeDialogWindowEffect(
                    isLightStatusBars = palette.isLightBackground,
                    isLightNavigationBars = palette.isLightBackground
                )
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = configuration.screenHeightDp.dp * 0.85f)
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 20.dp)
                ) {
                    Text(
                        text = "快捷功能与外观",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = palette.primaryTextColor,
                        modifier = Modifier.padding(bottom = 2.dp)
                    )
                    QuickFunctionsCards(
                        displayedTrack = activeTrack,
                        audioFormatInfo = audioFormatInfo,
                        matchedQualityBadge = matchedQualityBadge,
                        playlistSourceType = playlistSourceType,
                        isUsbExclusive = isUsbExclusiveMode,
                        usbDeviceName = connectedUsbDeviceName,
                        uacVersion = usbUacVersion,
                        usbDeviceDetails = usbDeviceDetails,
                        loudnessState = loudnessState,
                        eqState = effectiveEqState,
                        listenTogetherState = listenTogetherState,
                        listenTogetherCallbacks = listenTogetherCallbacks,
                        initialExpandListenTogether = expandListenTogetherOnQuickOpen,
                        blurCoverBg = blurCoverBg,
                        isCanvasBgEnabled = isCanvasBgEnabled,
                        playlistManager = effectivePlaylistManager,
                        ncmApi = ncmApi,
                        audioDownloadManager = effectiveDownloadManager,
                        palette = palette,
                        onRequestDownload = requestDownload,
                        onToggleUsbExclusive = { enabled ->
                            playerController.setUsbExclusiveMode(enabled)
                        },
                        onRequestUsbPermission = {
                            playerController.requestUsbPermission()
                        },
                        onToggleLoudness = {
                            playerController.setVolumeNormalizationEnabled(!loudnessState.isEnabled)
                        },
                        onOpenParametricEq = {
                            showParametricEqSheet = true
                        },
                        onToggleCanvasBg = onToggleCanvasBg,
                        onToggleBlurCoverBg = {
                            ThemePrefs.playerBlurCoverBackground = !blurCoverBg
                        },
                        canOpenWikiOrComments = wikiOrCommentSongId != null,
                        onOpenSongWiki = {
                            showQuickFunctionsPage = false
                            showSongWikiSheet = true
                        },
                        onOpenSongComments = {
                            showQuickFunctionsPage = false
                            showSongCommentSheet = true
                        }
                    )
                }
            }
        }

        PortraitPullDownDrawerOverlay(
            visible = !isLandscape && showQuickFunctionsPage,
            drawerState = quickFunctionsDrawerState,
            sheetTestTag = "quick_functions_sheet",
            systemBarPalette = palette,
            systemBarOverrideKey = "player_quick_functions_drawer"
        ) {
            SaltQuickFunctionsView(
                displayedTrack = activeTrack,
                audioFormatInfo = audioFormatInfo,
                matchedQualityBadge = matchedQualityBadge,
                playlistSourceType = playlistSourceType,
                isUsbExclusive = isUsbExclusiveMode,
                usbDeviceName = connectedUsbDeviceName,
                uacVersion = usbUacVersion,
                usbDeviceDetails = usbDeviceDetails,
                loudnessState = loudnessState,
                eqState = effectiveEqState,
                listenTogetherState = listenTogetherState,
                listenTogetherCallbacks = listenTogetherCallbacks,
                initialExpandListenTogether = expandListenTogetherOnQuickOpen,
                blurCoverBg = blurCoverBg,
                isCanvasBgEnabled = isCanvasBgEnabled,
                playlistManager = effectivePlaylistManager,
                ncmApi = ncmApi,
                audioDownloadManager = effectiveDownloadManager,
                palette = palette,
                currentPullOffsetPx = { quickFunctionsDrawerState.pullOffsetPx.value },
                onPullDelta = quickFunctionsDrawerState.onPullDelta,
                onPullSettle = quickFunctionsDrawerState.onPullSettle,
                onDismiss = { showQuickFunctionsPage = false },
                onRequestDownload = requestDownload,
                onToggleUsbExclusive = { enabled ->
                    playerController.setUsbExclusiveMode(enabled)
                },
                onRequestUsbPermission = {
                    playerController.requestUsbPermission()
                },
                onToggleLoudness = {
                    playerController.setVolumeNormalizationEnabled(!loudnessState.isEnabled)
                },
                onOpenParametricEq = {
                    showParametricEqSheet = true
                },
                onToggleCanvasBg = onToggleCanvasBg,
                onToggleBlurCoverBg = {
                    ThemePrefs.playerBlurCoverBackground = !blurCoverBg
                },
                canOpenWikiOrComments = wikiOrCommentSongId != null,
                onOpenSongWiki = {
                    showQuickFunctionsPage = false
                    showSongWikiSheet = true
                },
                onOpenSongComments = {
                    showQuickFunctionsPage = false
                    showSongCommentSheet = true
                }
            )
        }

        if (showParametricEqSheet) {
            Akari.NCM.player.ui.component.ParametricEqSheet(
                eqState = effectiveEqState,
                callbacks = effectiveEqCallbacks,
                onDismiss = { showParametricEqSheet = false }
            )
        }

        if (showSongWikiSheet && wikiOrCommentSongId != null && activeTrack != null) {
            Akari.NCM.player.ui.component.SongWikiSheet(
                songId = wikiOrCommentSongId,
                title = activeTrack.title,
                artist = activeTrack.artist,
                album = activeTrack.album,
                coverUrl = activeTrack.coverUrl,
                ncmApi = ncmApi,
                onDismiss = { showSongWikiSheet = false },
                onOpenComments = { showSongCommentSheet = true },
                onPlaySimilarSong = { similar ->
                    showSongWikiSheet = false
                    playerController.load(similar)
                    playerController.play()
                },
                onOpenRelatedPlaylist = onOpenRelatedPlaylist?.let { openPl ->
                    { target ->
                        showSongWikiSheet = false
                        openPl(target)
                    }
                }
            )
        }

        if (showSongCommentSheet && wikiOrCommentSongId != null && activeTrack != null) {
            Akari.NCM.player.ui.component.SongCommentSheet(
                songId = wikiOrCommentSongId,
                title = activeTrack.title,
                artist = activeTrack.artist,
                ncmApi = ncmApi,
                onDismiss = { showSongCommentSheet = false },
                onSeekToMs = { posMs ->
                    playerController.seekTo(posMs)
                },
                onOpenWiki = { showSongWikiSheet = true }
            )
        }

        localPendingDownloadSong?.let { songToDownload ->
            val userProfile by effectiveSessionManager.userProfileState.collectAsState()
            val defaultDownloadQuality by effectiveSessionManager.downloadQualityState.collectAsState()
            val specialFallbackTarget by effectiveSessionManager.specialQualityFallbackState.collectAsState()
            val downloadedTracks by effectiveDownloadManager.downloadedTracks.collectAsState()
            val userVipTier = if (effectiveSessionManager.isLoggedIn()) {
                userProfile?.vipTier ?: VipTier.NONE
            } else {
                VipTier.NONE
            }
            val effectiveDefaultDownloadQuality = remember(defaultDownloadQuality, userProfile) {
                effectiveSessionManager.getEffectiveDownloadQualityLevel()
            }
            val downloadedQualities = remember(downloadedTracks, songToDownload.id) {
                effectiveDownloadManager.getDownloadedQualityLevels(songToDownload.id)
            }
            DownloadQualitySelectionDialog(
                song = songToDownload,
                defaultQuality = effectiveDefaultDownloadQuality,
                userVipTier = userVipTier,
                isAlreadyDownloaded = effectiveDownloadManager.isDownloaded(songToDownload.id),
                downloadedQualities = downloadedQualities,
                specialFallbackTarget = specialFallbackTarget,
                loadAvailableQualities = {
                    availableQualitiesProvider?.invoke(songToDownload)
                        ?: ncmApi.getAvailableSongQualities(songToDownload.id)
                },
                onConfirmDownload = { chosenQuality ->
                    localPendingDownloadSong = null
                    Toast.makeText(
                        context,
                        "开始下载: ${songToDownload.title} (${chosenQuality.label})",
                        Toast.LENGTH_SHORT
                    ).show()
                    effectiveDownloadManager.enqueueDownload(songToDownload, chosenQuality) { result ->
                        val toastText = result.fold(
                            onSuccess = { "下载完成: ${songToDownload.title}" },
                            onFailure = { "下载失败: ${it.message ?: "未知错误"}" }
                        )
                        Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
                    }
                },
                onDismiss = { localPendingDownloadSong = null }
            )
        }

        if (showPlaybackQualityDialog && qualityControlTargetSong != null) {
            val userProfile by effectiveSessionManager.userProfileState.collectAsState()
            val unifiedQuality by effectiveSessionManager.qualityState.collectAsState()
            val networkIsolation by effectiveSessionManager.networkQualityIsolationState.collectAsState()
            val wifiQuality by effectiveSessionManager.wifiQualityState.collectAsState()
            val cellularQuality by effectiveSessionManager.cellularQualityState.collectAsState()
            val specialFallbackTarget by effectiveSessionManager.specialQualityFallbackState.collectAsState()
            val downloadedTracks by effectiveDownloadManager.downloadedTracks.collectAsState()
            val userVipTier = if (effectiveSessionManager.isLoggedIn()) {
                userProfile?.vipTier ?: VipTier.NONE
            } else {
                VipTier.NONE
            }
            val isWifiNow = remember(showPlaybackQualityDialog, networkIsolation) {
                effectiveSessionManager.isWifiConnected()
            }
            val effectiveDefaultPlaybackQuality = remember(
                unifiedQuality,
                networkIsolation,
                wifiQuality,
                cellularQuality,
                isWifiNow,
                userProfile
            ) {
                effectiveSessionManager.getEffectiveQualityLevel(isWifi = isWifiNow)
            }
            val currentPlayingQuality = remember(matchedQualityBadge, audioFormatInfo.qualityLevel) {
                matchedQualityBadge?.let { QualityLevel.fromValueOrNull(it.key) }
                    ?: QualityLevel.fromValueOrNull(audioFormatInfo.qualityLevel)
            }
            val downloadedQualities = remember(downloadedTracks, qualityControlTargetSong.id) {
                effectiveDownloadManager.getDownloadedQualityLevels(qualityControlTargetSong.id)
            }
            val networkHint = remember(networkIsolation, isWifiNow) {
                if (networkIsolation) {
                    if (isWifiNow) {
                        "当前网络: Wi-Fi · 切换将重新请求歌曲并更新 Wi-Fi 默认播放音质"
                    } else {
                        "当前网络: 移动数据 · 切换将重新请求歌曲并更新移动数据默认播放音质"
                    }
                } else {
                    "切换将重新请求当前歌曲并同步更新默认播放音质"
                }
            }
            PlaybackQualitySelectionDialog(
                song = qualityControlTargetSong,
                currentPlayingQuality = currentPlayingQuality,
                defaultQuality = effectiveDefaultPlaybackQuality,
                userVipTier = userVipTier,
                downloadedQualities = downloadedQualities,
                specialFallbackTarget = specialFallbackTarget,
                networkHint = networkHint,
                loadAvailableQualities = {
                    cloudAvailableQualities?.takeIf { it.isNotEmpty() }
                        ?: availableQualitiesProvider?.invoke(qualityControlTargetSong)
                        ?: ncmApi.getAvailableSongQualities(qualityControlTargetSong.id)
                },
                onConfirmQuality = { chosenQuality ->
                    showPlaybackQualityDialog = false
                    effectiveSessionManager.saveActivePlaybackQualityLevel(chosenQuality, isWifi = isWifiNow)
                    playerController.switchCurrentTrackQuality(chosenQuality)
                    val targetDesc = if (networkIsolation) {
                        if (isWifiNow) "Wi-Fi 默认播放音质" else "移动数据默认播放音质"
                    } else {
                        "默认播放音质"
                    }
                    Toast.makeText(
                        context,
                        "正在切换为 ${chosenQuality.label}，已同步更新$targetDesc",
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onDismiss = { showPlaybackQualityDialog = false }
            )
        }

        // ── 5. 全屏封面大图预览与保存 ───────────────────────────
        FullScreenCoverOverlay(
            visible = showFullScreenCover && !showPlayQueuePage && !showQuickFunctionsPage,
            coverUrl = coverUrl,
            trackTitle = activeTrack?.title,
            trackArtist = activeTrack?.artist,
            palette = palette,
            onDismiss = { showFullScreenCover = false }
        )
    }
}

@SuppressLint("DefaultLocale")
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun PlayerMainContentView(
    playerState: PlayerState,
    playerController: PlayerController,
    displayedTrack: PlayableMedia?,
    ncmApi: NcmApi,
    playlistManager: PlaylistManager,
    audioDownloadManager: AudioDownloadManager,
    palette: PlayerExpressivePalette,
    blurCoverBg: Boolean,
    dynamicBgController: PlayerDynamicBgController? = null,
    playerBackgroundMode: PlayerBackgroundMode = if (blurCoverBg) PlayerBackgroundMode.BLUR_COVER else PlayerBackgroundMode.SOLID_THEME,
    dynamicBgFillMode: DynamicBgFillMode = DynamicBgFillMode.CROP_FILL,
    isInlineMvMode: Boolean = false,
    onToggleCanvasBg: () -> Unit = {},
    onEnterInlineMv: () -> Unit = {},
    onExitInlineMv: () -> Unit = {},
    onOpenFullscreenMv: () -> Unit = {},
    isQueueOpen: Boolean = false,
    matchedQualityBadge: AudioQualityBadge? = null,
    canControlQuality: Boolean = false,
    onQualityBadgeClick: () -> Unit = {},
    activeMvId: Long = 0L,
    onWatchMvClick: () -> Unit = {},
    onBackClick: () -> Unit,
    onOpenQueueClick: () -> Unit,
    onOpenQuickFunctionsClick: () -> Unit,
    onOpenListenTogetherClick: () -> Unit = onOpenQuickFunctionsClick,
    canOpenComments: Boolean = false,
    onOpenCommentsClick: () -> Unit = {},
    listenTogetherState: Akari.NCM.player.core.together.ListenTogetherUiState = Akari.NCM.player.core.together.ListenTogetherUiState(),
    onLongPressCover: () -> Unit = {},
    onNavigateToArtist: ((NcmArtistBrief) -> Unit)? = null,
    onNavigateToAlbum: ((albumId: Long, albumName: String, artistName: String, coverUrl: String?) -> Unit)? = null
) {
    val currentTrack = displayedTrack

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val favoriteSongIds by playlistManager.favoriteSongIds.collectAsState()
    val playlistSourceType by playerState.playlistSourceType.collectAsState()
    val isFromLocalPlaylist = playlistSourceType == PlaylistSourceType.LOCAL
    val isFavorite = remember(currentTrack?.id, favoriteSongIds) {
        currentTrack?.let { favoriteSongIds.contains(it.id) } ?: false
    }

    // ── 播放状态（不在此顶层订阅高频 currentPositionMs / rememberSmoothPosition，避免整页 60~120Hz 全量重组） ──
    val isPlaying by playerState.isPlaying.collectAsState()
    val durationMs by playerState.durationMs.collectAsState()
    val repeatMode by playerState.repeatMode.collectAsState()
    val shuffleEnabled by playerState.shuffleEnabled.collectAsState()
    val infinitePlayMode by playerState.infinitePlayMode.collectAsState()

    // ── 歌词（优先直接复用引擎已加载的歌词状态，避免重复实例化 LyricsManager 造成双倍 IO 与网络开销） ──
    val engineLyricsFlow = playerState.currentLyricsResult
    val lyricResult: LyricResult = if (engineLyricsFlow != null) {
        val collected by engineLyricsFlow.collectAsState()
        collected
    } else {
        val lyricsManager = remember { LyricsManager(context, ncmApi) }
        var fallbackResult by remember { mutableStateOf(LyricResult(emptyList(), LyricSource.NONE)) }
        LaunchedEffect(currentTrack?.id, playlistSourceType) {
            fallbackResult = currentTrack?.let { lyricsManager.loadLyrics(it, playlistSourceType) }
                ?: LyricResult(emptyList(), LyricSource.NONE)
        }
        fallbackResult
    }
    val showTranslation by ThemePrefs.lyricShowTranslationFlow.collectAsState()
    val showRomaji by ThemePrefs.lyricShowRomajiFlow.collectAsState()
    val toggleShowTranslation: () -> Unit = { ThemePrefs.lyricShowTranslation = !ThemePrefs.lyricShowTranslation }
    val toggleShowRomaji: () -> Unit = { ThemePrefs.lyricShowRomaji = !ThemePrefs.lyricShowRomaji }
    var isLyricCopyMode by remember { mutableStateOf(false) }
    var selectedLyricIndices by remember { mutableStateOf<Set<Int>>(emptySet()) }
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(currentTrack?.id) {
        isLyricCopyMode = false
        selectedLyricIndices = emptySet()
    }

    // ── 动画 ───────────────────────────────────────────────────────────────────
    val progress = remember { Animatable(0f) }
    var isLyricsMode by remember { mutableStateOf(false) }
    var lyricsBackDragProgress by remember { mutableFloatStateOf(0f) }
    var isLyricsBackDragging by remember { mutableStateOf(false) }
    val p = if (isLyricsBackDragging) {
        (1f - PredictiveBackEasing.transform(lyricsBackDragProgress.coerceIn(0f, 1f)) * 0.88f).coerceIn(0f, 1f)
    } else {
        progress.value
    }
    val jobRef = remember { object { var job: Job? = null } }
    val lyricsListState = rememberLazyListState()

    fun goToLyrics() {
        jobRef.job?.cancel()
        isLyricsBackDragging = false
        lyricsBackDragProgress = 0f
        isLyricsMode = true
        jobRef.job = scope.launch {
            progress.animateTo(1f, tween(500, easing = EaseInOut))
        }
    }

    fun goToCover() {
        isLyricCopyMode = false
        selectedLyricIndices = emptySet()
        jobRef.job?.cancel()
        isLyricsBackDragging = false
        lyricsBackDragProgress = 0f
        jobRef.job = scope.launch {
            progress.animateTo(0f, tween(500, easing = EaseInOut))
            isLyricsMode = false
        }
    }

    // ── 位置量测：封面大图 ─────────────────────────────────────────────────────
    var largeCoverTopLeft by remember { mutableStateOf(Offset.Zero) }
    var largeCoverSizePx by remember { mutableStateOf(0f) }

    // ── 位置量测：迷你封面目标 ─────────────────────────────────────────────────
    val miniCoverSizePx = with(density) { 52.dp.toPx() }
    var miniCoverTopLeft by remember { mutableStateOf(Offset.Zero) }

    // ── 动画插值：封面覆层 ─────────────────────────────────────────────────────
    val coverX = lerpF(largeCoverTopLeft.x, miniCoverTopLeft.x, p)
    val coverY = lerpF(largeCoverTopLeft.y, miniCoverTopLeft.y, p)
    val coverW = lerpF(largeCoverSizePx, miniCoverSizePx, p)
    val cornerDp = with(density) { lerpF(28f, 12f, p).toDp() }
    val shadowDp = with(density) { lerpF(22f, 2f, p).toDp() }

    val coverUrl = currentTrack?.coverUrl
    val prevLyricAlpha = lerpF(1f, 0f, p)

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isLandscape = maxWidth > maxHeight || maxWidth >= 550.dp
        val isShortLandscape = isLandscape && maxHeight < 500.dp
        val supportsLyricsToggle = !isLandscape || isShortLandscape

        val dynamicBgUiState = dynamicBgController?.uiState?.collectAsState()?.value
        val isDynamicVideoModeEnabled = playerBackgroundMode == PlayerBackgroundMode.DYNAMIC_VIDEO &&
            dynamicBgController != null
        val isCanvasFirstFrameRendered = dynamicBgUiState?.isFirstFrameRendered == true
        val visualMode = resolvePlayerVisualMode(
            isInlineMvRequested = isInlineMvMode && !isLandscape,
            hasActiveMv = activeMvId > 0L,
            isDynamicVideoModeEnabled = isDynamicVideoModeEnabled,
            isCanvasFirstFrameRendered = isCanvasFirstFrameRendered,
            isLyricsExpanded = isLyricsMode,
            dynamicBgSourceType = dynamicBgUiState?.sourceType ?: Akari.NCM.player.player.video.DynamicBgSourceType.NONE
        )
        val isInlineMvVisual = visualMode == PlayerVisualMode.INLINE_MV
        val handleEnterInlineMv: () -> Unit = {
            if (isLyricsMode) {
                goToCover()
            }
            onEnterInlineMv()
        }

        BackHandler(enabled = isLyricCopyMode && !isQueueOpen) {
            isLyricCopyMode = false
            selectedLyricIndices = emptySet()
        }

        BackHandler(enabled = isInlineMvVisual && !isQueueOpen && !isLyricCopyMode) {
            onExitInlineMv()
        }

        PredictiveBackHandler(enabled = isLyricsMode && supportsLyricsToggle && !isQueueOpen && !isLyricCopyMode) { backEvents ->
            jobRef.job?.cancel()
            try {
                isLyricsBackDragging = true
                lyricsBackDragProgress = 0f
                backEvents.collect { event ->
                    lyricsBackDragProgress = event.progress.coerceIn(0f, 1f)
                }
                val settledP = (1f - PredictiveBackEasing.transform(lyricsBackDragProgress) * 0.88f).coerceIn(0f, 1f)
                progress.snapTo(settledP)
                isLyricsBackDragging = false
                lyricsBackDragProgress = 0f
                progress.animateTo(0f, tween(PREDICTIVE_BACK_COMMIT_DURATION_MS, easing = EaseInOut))
                isLyricsMode = false
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    val settledP = (1f - PredictiveBackEasing.transform(lyricsBackDragProgress) * 0.88f).coerceIn(0f, 1f)
                    progress.snapTo(settledP)
                    isLyricsBackDragging = false
                    lyricsBackDragProgress = 0f
                    progress.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
                throw e
            }
        }

        val contrastLevel by ThemePrefs.contrastLevelFlow.collectAsState()
        val isGlasmioActive = LocalGlasmioEnabled.current && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

        AmeGlasmioPlayerBackdrop(
            palette = palette,
            contrastLevel = contrastLevel,
            modifier = Modifier.fillMaxSize(),
            backgroundContent = {
                // ── 播放页背景层（支持动态视频背景、Canvas 纵收动画与内嵌 MV 影院哑光底） ──
                PlayerBackgroundLayer(
                    coverUrl = coverUrl,
                    blurCoverBg = blurCoverBg,
                    palette = palette,
                    dynamicBgController = dynamicBgController,
                    backgroundMode = playerBackgroundMode,
                    dynamicBgFillMode = dynamicBgFillMode,
                    isInlineMvActive = isInlineMvVisual
                )
            },
            foregroundContent = {

        val TitleAndArtistBlock: @Composable (Modifier) -> Unit = { modifier ->
            val artistCandidates = remember(currentTrack) {
                currentTrack?.extractArtistCandidates().orEmpty()
            }
            val onlineAlbumId = when (val track = currentTrack) {
                is PlayableMedia.Online -> track.albumId
                is PlayableMedia.LocalNcm -> track.albumId
                null -> 0L
            }
            val hasAlbum = !currentTrack?.album.isNullOrBlank()
            var showArtistSelector by remember(currentTrack?.id) { mutableStateOf(false) }
            var artistAnchorHeightPx by remember { mutableIntStateOf(0) }

            Column(modifier = modifier) {
                Text(
                    text = currentTrack?.title ?: "未在播放",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = palette.primaryTextColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .combinedClickable(
                            enabled = currentTrack != null,
                            onClick = {},
                            onLongClick = {
                                val title = currentTrack?.title.orEmpty()
                                if (title.isNotBlank()) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    copyOriginalTextToClipboard(context, "曲名", title, "已复制曲名")
                                }
                            }
                        )
                        .testTag("player_title_text")
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .onSizeChanged { artistAnchorHeightPx = it.height }
                    ) {
                        Text(
                            text = currentTrack?.artist ?: "未知歌手",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.secondaryTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .combinedClickable(
                                    enabled = currentTrack != null,
                                    onClick = {
                                        if (artistCandidates.size > 1) {
                                            showArtistSelector = true
                                        } else {
                                            artistCandidates.firstOrNull()?.let { onNavigateToArtist?.invoke(it) }
                                        }
                                    },
                                    onLongClick = {
                                        val artist = currentTrack?.artist.orEmpty()
                                        if (artist.isNotBlank()) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            copyOriginalTextToClipboard(context, "歌手", artist, "已复制歌手")
                                        }
                                    }
                                )
                                .testTag("player_artist_click")
                        )
                        if (showArtistSelector && artistCandidates.size > 1) {
                            Popup(
                                alignment = Alignment.TopStart,
                                offset = IntOffset(0, artistAnchorHeightPx + with(density) { 6.dp.roundToPx() }),
                                onDismissRequest = { showArtistSelector = false },
                                properties = PopupProperties(focusable = true)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = palette.cardSurfaceColor.copy(alpha = 0.96f),
                                    modifier = Modifier
                                        .widthIn(min = 160.dp, max = 260.dp)
                                        .testTag("player_artist_selector_box")
                                ) {
                                    Column(modifier = Modifier.padding(vertical = 6.dp)) {
                                        Text(
                                            text = "选择歌手",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = palette.secondaryTextColor,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                                        )
                                        artistCandidates.forEach { candidate ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .combinedClickable(
                                                        onClick = {
                                                            showArtistSelector = false
                                                            onNavigateToArtist?.invoke(candidate)
                                                        },
                                                        onLongClick = {
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            copyOriginalTextToClipboard(context, "歌手", candidate.name, "已复制歌手")
                                                        }
                                                    )
                                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Person,
                                                    contentDescription = null,
                                                    tint = palette.playedLyricColor,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                Text(
                                                    text = candidate.name,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = palette.primaryTextColor,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (hasAlbum) {
                        Text(
                            text = " · ",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.secondaryTextColor
                        )
                        Text(
                            text = currentTrack?.album.orEmpty(),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.secondaryTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .clip(RoundedCornerShape(6.dp))
                                .combinedClickable(
                                    enabled = currentTrack != null,
                                    onClick = {
                                        if (onlineAlbumId > 0L || onNavigateToAlbum != null) {
                                            val albumName = currentTrack?.album.orEmpty()
                                            val artistName = currentTrack?.artist.orEmpty()
                                            onNavigateToAlbum?.invoke(onlineAlbumId, albumName, artistName, currentTrack?.coverUrl)
                                        }
                                    },
                                    onLongClick = {
                                        val album = currentTrack?.album.orEmpty()
                                        if (album.isNotBlank()) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            copyOriginalTextToClipboard(context, "专辑", album, "已复制专辑")
                                        }
                                    }
                                )
                                .testTag("player_album_click")
                        )
                    }
                }
            }
        }

        val CurrentLyricBlock: @Composable (Alignment.Horizontal) -> Unit = { align ->
            PlayerCurrentLyricSection(
                playerState = playerState,
                isPlaying = isPlaying,
                durationMs = durationMs,
                lyricResult = lyricResult,
                showTranslation = showTranslation,
                showRomaji = showRomaji,
                palette = palette,
                align = align
            )
        }

        val ProgressBarBlock: @Composable () -> Unit = {
            PlayerProgressBarSection(
                playerState = playerState,
                playerController = playerController,
                currentTrack = currentTrack,
                durationMs = durationMs,
                palette = palette,
                matchedQualityBadge = matchedQualityBadge,
                canControlQuality = canControlQuality,
                onQualityBadgeClick = onQualityBadgeClick,
                activeMvId = activeMvId,
                isInlineMvActive = isInlineMvVisual,
                onWatchMvClick = {
                    if (!isLandscape && dynamicBgController != null) {
                        if (isInlineMvVisual) onExitInlineMv() else handleEnterInlineMv()
                    } else {
                        onWatchMvClick()
                    }
                }
            )
        }

        val ControlsBlock: @Composable () -> Unit = {
            val playCorner by animateDpAsState(
                targetValue = if (isPlaying) 22.dp else 36.dp,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "ExpressivePlayCorner"
            )
            val glassSecondaryIconTint = remember(palette) {
                ensureContrastAcross(
                    foreground = palette.primaryTextColor,
                    backgrounds = listOf(palette.effectiveBackgroundColor, palette.cardSurfaceColor),
                    minRatio = 4.5f,
                    preferChroma = false
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isGlasmioActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    AmeGlasmioControlSurface(
                        onClick = { playerController.skipToPrevious() },
                        shape = ContinuousRoundedRectangle(22.dp),
                        prominent = false,
                        modifier = Modifier.size(width = 64.dp, height = 54.dp)
                    ) {
                        Icon(
                            Icons.Rounded.SkipPrevious,
                            contentDescription = "上一首",
                            tint = glassSecondaryIconTint,
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    AmeGlasmioControlSurface(
                        onClick = { playerController.togglePlayPause() },
                        shape = ContinuousRoundedRectangle(playCorner),
                        prominent = true,
                        tintColor = palette.primaryButtonContainer,
                        modifier = Modifier.size(width = 88.dp, height = 68.dp)
                    ) {
                        Icon(
                            if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "播放/暂停",
                            tint = palette.onPrimaryButton,
                            modifier = Modifier.size(38.dp)
                        )
                    }

                    AmeGlasmioControlSurface(
                        onClick = { playerController.skipToNext() },
                        shape = ContinuousRoundedRectangle(22.dp),
                        prominent = false,
                        modifier = Modifier.size(width = 64.dp, height = 54.dp)
                    ) {
                        Icon(
                            Icons.Rounded.SkipNext,
                            contentDescription = "下一首",
                            tint = glassSecondaryIconTint,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                } else {
                    Surface(
                        onClick = { playerController.skipToPrevious() },
                        shape = RoundedCornerShape(22.dp),
                        color = palette.secondaryButtonContainer,
                        modifier = Modifier.size(width = 64.dp, height = 54.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.SkipPrevious,
                                contentDescription = "上一首",
                                tint = palette.onSecondaryButton,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    }

                    Surface(
                        onClick = { playerController.togglePlayPause() },
                        shape = RoundedCornerShape(playCorner),
                        color = palette.primaryButtonContainer,
                        modifier = Modifier.size(width = 88.dp, height = 68.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = "播放/暂停",
                                tint = palette.onPrimaryButton,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                    }

                    Surface(
                        onClick = { playerController.skipToNext() },
                        shape = RoundedCornerShape(22.dp),
                        color = palette.secondaryButtonContainer,
                        modifier = Modifier.size(width = 64.dp, height = 54.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.SkipNext,
                                contentDescription = "下一首",
                                tint = palette.onSecondaryButton,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    }
                }
            }
        }

        val ToolbarBlock: @Composable () -> Unit = {
            val btnSize = 48.dp
            val iconSize = 24.dp
            val bottomIconColor = if (isGlasmioActive) {
                ensureContrastAcross(
                    foreground = palette.playedLyricColor,
                    backgrounds = listOf(palette.effectiveBackgroundColor, palette.cardSurfaceColor),
                    minRatio = 4.5f,
                    preferChroma = true
                )
            } else {
                ensureContrast(
                    foreground = palette.playedLyricColor,
                    background = palette.effectiveBackgroundColor,
                    minRatio = 4.5f,
                    preferChroma = true
                )
            }
            val toolbarRow: @Composable (Modifier) -> Unit = { rowModifier ->
                Row(
                    modifier = rowModifier,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = {
                            if (infinitePlayMode.isActive) {
                                android.widget.Toast.makeText(context, "无限模式", android.widget.Toast.LENGTH_SHORT).show()
                            } else if (shuffleEnabled) {
                                playerController.toggleShuffle()
                                playerController.setRepeatMode(RepeatMode.OFF)
                            } else when (repeatMode) {
                                RepeatMode.OFF -> playerController.setRepeatMode(RepeatMode.ONE)
                                RepeatMode.ONE -> {
                                    playerController.setRepeatMode(RepeatMode.OFF)
                                    playerController.toggleShuffle()
                                }
                                else -> playerController.setRepeatMode(RepeatMode.OFF)
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = Color.Transparent,
                        modifier = Modifier
                            .size(btnSize)
                            .testTag("btn_play_mode")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (infinitePlayMode.isActive) {
                                Text(
                                    text = "∞",
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = bottomIconColor,
                                    modifier = Modifier.semantics {
                                        contentDescription = "无限模式"
                                    }
                                )
                            } else {
                                val (modeIcon, modeDesc) = when {
                                    shuffleEnabled -> Pair(Icons.Rounded.Shuffle, "随机播放")
                                    repeatMode == RepeatMode.ONE -> Pair(Icons.Rounded.RepeatOne, "单曲循环")
                                    else -> Pair(Icons.AutoMirrored.Rounded.ArrowForward, "顺序播放")
                                }
                                Icon(
                                    modeIcon,
                                    modeDesc,
                                    tint = bottomIconColor,
                                    modifier = Modifier.size(iconSize)
                                )
                            }
                        }
                    }

                    Surface(
                        onClick = onOpenQueueClick,
                        shape = RoundedCornerShape(16.dp),
                        color = Color.Transparent,
                        modifier = Modifier
                            .size(btnSize)
                            .testTag("btn_open_queue")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.AutoMirrored.Rounded.QueueMusic,
                                "播放队列",
                                tint = bottomIconColor,
                                modifier = Modifier.size(iconSize)
                            )
                        }
                    }

                    Surface(
                        onClick = onOpenQuickFunctionsClick,
                        shape = RoundedCornerShape(16.dp),
                        color = Color.Transparent,
                        modifier = Modifier
                            .size(btnSize)
                            .testTag("btn_quick_functions")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.MoreHoriz,
                                "快捷功能",
                                tint = bottomIconColor,
                                modifier = Modifier.size(iconSize)
                            )
                            androidx.compose.animation.AnimatedVisibility(
                                visible = listenTogetherState.isInRoom || listenTogetherState.hasPendingInvite,
                                enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.5f, animationSpec = tween(200)),
                                exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.5f, animationSpec = tween(150)),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 8.dp, end = 8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (listenTogetherState.isActivelySyncing) {
                                                Color(0xFF72E8A8)
                                            } else {
                                                palette.playedLyricColor
                                            }
                                        )
                                )
                            }
                        }
                    }

                    if (canOpenComments) {
                        Surface(
                            onClick = onOpenCommentsClick,
                            shape = RoundedCornerShape(16.dp),
                            color = Color.Transparent,
                            modifier = Modifier
                                .size(btnSize)
                                .testTag("btn_open_comments")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.ChatBubbleOutline,
                                    "评论",
                                    tint = bottomIconColor,
                                    modifier = Modifier.size(iconSize)
                                )
                            }
                        }
                    }

                    if (!isFromLocalPlaylist) {
                        Surface(
                            onClick = {
                                val track = currentTrack ?: return@Surface
                                val isNowFav = playlistManager.toggleFavorite(track)
                                val autoResult = if (isNowFav) {
                                    audioDownloadManager.maybeAutoDownloadOnFavorite(track)
                                } else {
                                    AutoDownloadTriggerResult.SKIPPED_DISABLED
                                }
                                val msg = when {
                                    !isNowFav -> "已取消云端喜欢"
                                    autoResult == AutoDownloadTriggerResult.STARTED -> "已添加到云端喜欢，正在自动下载"
                                    autoResult == AutoDownloadTriggerResult.SKIPPED_NOT_WIFI -> "已添加到云端喜欢（当前非 Wi-Fi，已跳过自动下载）"
                                    else -> "已添加到云端喜欢"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                scope.launch(Dispatchers.IO) {
                                    ncmApi.likeSong(track.id, isNowFav)
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = Color.Transparent,
                            modifier = Modifier
                                .size(btnSize)
                                .testTag("btn_favorite_song")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                    contentDescription = if (isFavorite) "取消喜欢" else "喜欢",
                                    tint = if (isFavorite) bottomIconColor else bottomIconColor,
                                    modifier = Modifier.size(iconSize)
                                )
                            }
                        }
                    }
                }
            }

            if (isGlasmioActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                AmeGlasmioCapsuleContainer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    toolbarRow(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            } else {
                toolbarRow(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                )
            }
        }

        val CollapsibleControlsAndToolbarBlock: @Composable (androidx.compose.ui.unit.Dp) -> Unit = { topSpacing ->
            AnimatedVisibility(
                visible = !isLyricCopyMode,
                enter = slideInVertically(
                    initialOffsetY = { it / 2 },
                    animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
                ) + expandVertically(
                    expandFrom = Alignment.Top,
                    animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
                ) + fadeIn(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)),
                exit = slideOutVertically(
                    targetOffsetY = { it / 2 },
                    animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
                ) + shrinkVertically(
                    shrinkTowards = Alignment.Top,
                    animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
                ) + fadeOut(animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("player_controls_and_toolbar")
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(topSpacing))
                    ControlsBlock()
                    Spacer(Modifier.height(8.dp))
                    ToolbarBlock()
                }
            }
        }

        Box(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
            val containerWidth = this@BoxWithConstraints.maxWidth
            val containerHeight = this@BoxWithConstraints.maxHeight

            if (isLandscape) {
                val isShortLandscape = containerHeight < 500.dp
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 32.dp, vertical = 16.dp)
                ) {
                    if (isShortLandscape) {
                        BoxWithConstraints(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            val titleHeight = 72.dp
                            val maxCoverSize = minOf(maxWidth, maxHeight - titleHeight) * 0.9f

                            Column(
                                modifier = Modifier.width(maxCoverSize),
                                horizontalAlignment = Alignment.Start,
                                verticalArrangement = Arrangement.Center
                            ) {
                                TitleAndArtistBlock(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 16.dp)
                                )

                                Box(
                                    modifier = Modifier
                                        .size(maxCoverSize)
                                        .clip(RoundedCornerShape(24.dp))
                                        .then(
                                            if (!isQueueOpen && !coverUrl.isNullOrBlank()) {
                                                Modifier.combinedClickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null,
                                                    onClick = {},
                                                    onLongClick = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        onLongPressCover()
                                                    }
                                                )
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .testTag("player_album_cover")
                                ) {
                                    if (coverUrl != null) {
                                        AsyncImage(
                                            model = coverUrl,
                                            contentDescription = null,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                    } else {
                                        Box(
                                            Modifier
                                                .fillMaxSize()
                                                .background(palette.secondaryButtonContainer),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                painter = androidx.compose.ui.res.painterResource(id = Akari.NCM.player.R.drawable.ic_ame_status),
                                                contentDescription = null,
                                                tint = palette.onSecondaryButton,
                                                modifier = Modifier.size(maxCoverSize * 0.45f)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.width(48.dp))

                        BoxWithConstraints(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            val rightMaxHeight = maxHeight
                            Column(modifier = Modifier.fillMaxSize()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(
                                            enabled = isLyricsMode && !isLyricCopyMode,
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = { goToCover() }
                                        )
                                        .padding(bottom = 8.dp),
                                    contentAlignment = Alignment.CenterEnd
                                ) {
                                    LyricTranslateToggleButton(
                                        hasTranslation = lyricResult.hasTranslation,
                                        hasRomaji = lyricResult.hasRomaji,
                                        showTranslation = showTranslation,
                                        showRomaji = showRomaji,
                                        onToggleTranslation = toggleShowTranslation,
                                        onToggleRomaji = toggleShowRomaji,
                                        palette = palette,
                                        modifier = Modifier.testTag("btn_player_top_translate")
                                    )
                                }

                                Box(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isLyricsMode) {
                                        PlayerLiveFullLyricsSection(
                                            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = p },
                                            playerState = playerState,
                                            isPlaying = isPlaying,
                                            durationMs = durationMs,
                                            lyricResult = lyricResult,
                                            showTranslation = showTranslation,
                                            showRomaji = showRomaji,
                                            palette = palette,
                                            listState = lyricsListState,
                                            onLyricClick = { playerController.seekTo(it) },
                                            onCollapseLyrics = { goToCover() },
                                            isCopyMode = isLyricCopyMode,
                                            selectedIndices = selectedLyricIndices,
                                            onEnterCopyMode = { idx ->
                                                isLyricCopyMode = true
                                                selectedLyricIndices = setOf(idx)
                                            },
                                            onToggleSelectLine = { idx ->
                                                selectedLyricIndices = if (idx in selectedLyricIndices) {
                                                    selectedLyricIndices - idx
                                                } else {
                                                    selectedLyricIndices + idx
                                                }
                                            },
                                            onSelectAll = {
                                                selectedLyricIndices = if (selectedLyricIndices.size == lyricResult.lines.size) {
                                                    emptySet()
                                                } else {
                                                    lyricResult.lines.indices.toSet()
                                                }
                                            },
                                            onCopySelected = {
                                                val text = formatLyricsForCopy(
                                                    lines = lyricResult.lines,
                                                    selectedIndices = selectedLyricIndices,
                                                    includeTranslation = showTranslation && lyricResult.hasTranslation,
                                                    includeRomaji = showRomaji && lyricResult.hasRomaji
                                                )
                                                if (copyOriginalTextToClipboard(context, "歌词", text, "已复制 ${selectedLyricIndices.size} 句歌词")) {
                                                    isLyricCopyMode = false
                                                    selectedLyricIndices = emptySet()
                                                }
                                            }
                                        )
                                    }

                                    if (p < 1f) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .graphicsLayer { alpha = 1f - p },
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center
                                        ) {
                                            val controlsHeight = 220.dp
                                            val availableHeight = rightMaxHeight - controlsHeight
                                            val fixedLineHeight = 64.dp
                                            val maxLinesCount = when {
                                                availableHeight >= fixedLineHeight * 3 -> 3
                                                availableHeight >= fixedLineHeight * 2 -> 2
                                                else -> 1
                                            }

                                            PlayerShortLandscapeLyricSection(
                                                playerState = playerState,
                                                isPlaying = isPlaying,
                                                durationMs = durationMs,
                                                lyricResult = lyricResult,
                                                showTranslation = showTranslation,
                                                showRomaji = showRomaji,
                                                palette = palette,
                                                fixedLineHeight = fixedLineHeight,
                                                maxLinesCount = maxLinesCount,
                                                onClickExpand = { goToLyrics() }
                                            )

                                            Spacer(Modifier.height(16.dp))
                                            ProgressBarBlock()
                                            Spacer(Modifier.height(8.dp))
                                            ControlsBlock()
                                            Spacer(Modifier.height(8.dp))
                                            ToolbarBlock()
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        // Wide Landscape: Left Side Cover + Controls, Right Side Full Lyrics
                        BoxWithConstraints(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            val controlsHeight = 160.dp
                            val topPadding = 48.dp
                            val availableHeightForCover = maxHeight - controlsHeight - topPadding - 16.dp
                            val maxCoverSize = minOf(maxWidth * 0.85f, availableHeightForCover)

                            Column(
                                modifier = Modifier.fillMaxWidth().padding(top = topPadding),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(maxCoverSize)
                                        .clip(RoundedCornerShape(24.dp))
                                        .then(
                                            if (!isQueueOpen && !coverUrl.isNullOrBlank()) {
                                                Modifier.combinedClickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null,
                                                    onClick = {},
                                                    onLongClick = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        onLongPressCover()
                                                    }
                                                )
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .testTag("player_album_cover")
                                ) {
                                    if (coverUrl != null) {
                                        AsyncImage(
                                            model = coverUrl,
                                            contentDescription = null,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                    } else {
                                        Box(
                                            Modifier
                                                .fillMaxSize()
                                                .background(palette.secondaryButtonContainer),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                painter = androidx.compose.ui.res.painterResource(id = Akari.NCM.player.R.drawable.ic_ame_status),
                                                contentDescription = null,
                                                tint = palette.onSecondaryButton,
                                                modifier = Modifier.size(maxCoverSize * 0.45f)
                                            )
                                        }
                                    }
                                }

                                Spacer(Modifier.height(20.dp))

                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    TitleAndArtistBlock(Modifier.fillMaxWidth(0.92f))
                                    Spacer(Modifier.height(14.dp))
                                    ProgressBarBlock()
                                    CollapsibleControlsAndToolbarBlock(8.dp)
                                }
                            }
                        }

                        Spacer(Modifier.width(32.dp))

                        Column(
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 4.dp),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                LyricTranslateToggleButton(
                                    hasTranslation = lyricResult.hasTranslation,
                                    hasRomaji = lyricResult.hasRomaji,
                                    showTranslation = showTranslation,
                                    showRomaji = showRomaji,
                                    onToggleTranslation = toggleShowTranslation,
                                    onToggleRomaji = toggleShowRomaji,
                                    palette = palette,
                                    modifier = Modifier.testTag("btn_player_top_translate")
                                )
                            }

                            PlayerLiveFullLyricsSection(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                playerState = playerState,
                                isPlaying = isPlaying,
                                durationMs = durationMs,
                                lyricResult = lyricResult,
                                showTranslation = showTranslation,
                                showRomaji = showRomaji,
                                palette = palette,
                                listState = lyricsListState,
                                onLyricClick = { playerController.seekTo(it) },
                                onCollapseLyrics = { goToCover() },
                                isCopyMode = isLyricCopyMode,
                                selectedIndices = selectedLyricIndices,
                                onEnterCopyMode = { idx ->
                                    isLyricCopyMode = true
                                    selectedLyricIndices = setOf(idx)
                                },
                                onToggleSelectLine = { idx ->
                                    selectedLyricIndices = if (idx in selectedLyricIndices) {
                                        selectedLyricIndices - idx
                                    } else {
                                        selectedLyricIndices + idx
                                    }
                                },
                                onSelectAll = {
                                    selectedLyricIndices = if (selectedLyricIndices.size == lyricResult.lines.size) {
                                        emptySet()
                                    } else {
                                        lyricResult.lines.indices.toSet()
                                    }
                                },
                                onCopySelected = {
                                    val text = formatLyricsForCopy(
                                        lines = lyricResult.lines,
                                        selectedIndices = selectedLyricIndices,
                                        includeTranslation = showTranslation && lyricResult.hasTranslation,
                                        includeRomaji = showRomaji && lyricResult.hasRomaji
                                    )
                                    if (copyOriginalTextToClipboard(context, "歌词", text, "已复制 ${selectedLyricIndices.size} 句歌词")) {
                                        isLyricCopyMode = false
                                        selectedLyricIndices = emptySet()
                                    }
                                }
                            )
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    IconButton(
                        onClick = {
                            if (isLyricCopyMode) {
                                isLyricCopyMode = false
                                selectedLyricIndices = emptySet()
                            } else {
                                onBackClick()
                            }
                        },
                        modifier = Modifier
                            .padding(16.dp)
                            .testTag(if (isLyricCopyMode) "btn_exit_lyric_copy_mode" else "btn_player_back")
                    ) {
                        Icon(
                            if (isLyricCopyMode) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.ArrowBack,
                            if (isLyricCopyMode) "退出歌词复制" else "返回",
                            tint = palette.primaryTextColor,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            } else {
                // Portrait Layout
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp)
                ) {
                    // ── 顶部栏 (展开歌词后翻译开关保持在右上角，点击顶部空白区域可收起歌词) ────────
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .clickable(
                                enabled = isLyricsMode && !isLyricCopyMode,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { goToCover() }
                            )
                            .testTag("player_top_header_blank"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            onClick = {
                                if (isLyricCopyMode) {
                                    isLyricCopyMode = false
                                    selectedLyricIndices = emptySet()
                                } else {
                                    onBackClick()
                                }
                            },
                            shape = CircleShape,
                            color = palette.secondaryButtonContainer.copy(alpha = 0.72f),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag(if (isLyricCopyMode) "btn_exit_lyric_copy_mode" else "btn_player_back")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    if (isLyricCopyMode) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.ArrowBack,
                                    if (isLyricCopyMode) "退出歌词复制" else "返回",
                                    tint = palette.onSecondaryButton
                                )
                            }
                        }

                        val showTopCanvasToggle = shouldShowTopCanvasToggle(
                            isLyricsMode = isLyricsMode,
                            isLyricCopyMode = isLyricCopyMode,
                            isInlineMvVisual = isInlineMvVisual,
                            hasCanvasAsset = dynamicBgUiState?.hasCanvasAsset == true
                        )
                        if (!showTopCanvasToggle && !isLyricCopyMode) {
                            Akari.NCM.player.ui.component.PlayerListenTogetherPill(
                                state = listenTogetherState,
                                palette = palette,
                                onClick = onOpenListenTogetherClick,
                                modifier = Modifier.padding(horizontal = 8.dp)
                            )
                        }
                        if (showTopCanvasToggle) {
                            Surface(
                                onClick = onToggleCanvasBg,
                                shape = CircleShape,
                                color = if (isDynamicVideoModeEnabled) {
                                    Color(0xAA16161C)
                                } else {
                                    palette.secondaryButtonContainer.copy(alpha = 0.62f)
                                },
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (isDynamicVideoModeEnabled) {
                                        palette.primaryButtonContainer.copy(alpha = 0.55f)
                                    } else {
                                        Color.White.copy(alpha = 0.14f)
                                    }
                                ),
                                modifier = Modifier.testTag("btn_player_top_canvas_toggle")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isDynamicVideoModeEnabled) {
                                                    palette.primaryButtonContainer
                                                } else {
                                                    palette.secondaryTextColor.copy(alpha = 0.55f)
                                                }
                                            )
                                    )
                                    Text(
                                        text = if (isDynamicVideoModeEnabled) "Canvas · 开" else "Canvas · 关",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isDynamicVideoModeEnabled) {
                                            Color.White
                                        } else {
                                            palette.onSecondaryButton
                                        },
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        LyricTranslateToggleButton(
                            hasTranslation = lyricResult.hasTranslation,
                            hasRomaji = lyricResult.hasRomaji,
                            showTranslation = showTranslation,
                            showRomaji = showRomaji,
                            onToggleTranslation = toggleShowTranslation,
                            onToggleRomaji = toggleShowRomaji,
                            palette = palette,
                            modifier = Modifier.testTag("btn_player_top_translate")
                        )
                    }

                    // ── 标题行 (展开歌词时点击歌词上方的区域可收起歌词) ────────────────────────────
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                enabled = isLyricsMode && !isLyricCopyMode,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { goToCover() }
                            )
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Spacer(Modifier.width((52.dp + 12.dp) * p))

                            TitleAndArtistBlock(
                                Modifier
                                    .weight(1f)
                                    .onGloballyPositioned { coords ->
                                        val colPos = coords.positionInRoot()
                                        val colH = coords.size.height.toFloat()
                                        val mx = colPos.x - with(density) { (52.dp + 12.dp).toPx() }
                                        val my = colPos.y + (colH - miniCoverSizePx) / 2f
                                        if ((miniCoverTopLeft - Offset(mx, my)).getDistanceSquared() > 1f) {
                                            miniCoverTopLeft = Offset(mx, my)
                                        }
                                    }
                            )
                        }

                        Spacer(Modifier.height(14.dp))
                    }

                    // ── 内容区 ────────────────────────────────────────────────────────
                    val audioPocketAlpha by animateFloatAsState(
                        targetValue = if (isInlineMvVisual) 0f else 1f,
                        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                        label = "AudioPocketAlpha"
                    )
                    BoxWithConstraints(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        val maxCoverSize = minOf(maxWidth * 0.82f, maxHeight * 0.75f)

                        if (p < 1f) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer { alpha = audioPocketAlpha },
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 12.dp)
                                        .size(maxCoverSize)
                                        .onGloballyPositioned { coords ->
                                            largeCoverTopLeft = coords.positionInRoot()
                                            largeCoverSizePx = coords.size.width.toFloat()
                                        }
                                ) {
                                    // Canvas 9:16 沉浸态下隐藏 1:1 封面，在此保留「查看原图」入口以便预览高清专辑图
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = visualMode == PlayerVisualMode.CANVAS &&
                                            !isLyricsMode &&
                                            p < 0.05f &&
                                            !coverUrl.isNullOrBlank(),
                                        enter = fadeIn(tween(300, easing = FastOutSlowInEasing)),
                                        exit = fadeOut(tween(180, easing = FastOutSlowInEasing)),
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(bottom = 8.dp)
                                    ) {
                                        SpotifySwitchModePill(
                                            label = "查看原图",
                                            icon = Icons.Rounded.PhotoSizeSelectActual,
                                            onClick = onLongPressCover,
                                            modifier = Modifier.testTag("btn_canvas_view_cover")
                                        )
                                    }
                                }

                                // 未展开时的歌词区域作为展开歌词的触发范围（内嵌 MV 时自动淡出收起，不推动底部控件）
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .clickable(
                                            enabled = !isLyricsMode && !isInlineMvVisual,
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = { goToLyrics() }
                                        )
                                        .testTag("collapsed_lyric_expand_trigger"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .graphicsLayer {
                                                alpha = prevLyricAlpha
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CurrentLyricBlock(Alignment.CenterHorizontally)
                                    }
                                }
                            }
                        }

                        // ── 同页竖屏全出血 16:9 内嵌 MV 舞台（复用单例静音解码器，零音频干扰）──
                        if (dynamicBgController != null) {
                            androidx.compose.animation.AnimatedVisibility(
                                visible = isInlineMvVisual && !isLyricsMode,
                                enter = fadeIn(tween(380, delayMillis = 60, easing = FastOutSlowInEasing)) +
                                    scaleIn(
                                        initialScale = 0.90f,
                                        animationSpec = tween(420, easing = FastOutSlowInEasing)
                                    ),
                                exit = fadeOut(tween(240, easing = FastOutSlowInEasing)) +
                                    scaleOut(
                                        targetScale = 0.92f,
                                        animationSpec = tween(260, easing = FastOutSlowInEasing)
                                    ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                PortraitInlineMvStage(
                                    dynamicBgController = dynamicBgController,
                                    dynamicBgState = dynamicBgUiState,
                                    coverUrl = coverUrl,
                                    palette = palette,
                                    onOpenFullscreen = onOpenFullscreenMv
                                )
                            }
                        }

                        if (isLyricsMode) {
                            PlayerLiveFullLyricsSection(
                                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = p },
                                playerState = playerState,
                                isPlaying = isPlaying,
                                durationMs = durationMs,
                                lyricResult = lyricResult,
                                showTranslation = showTranslation,
                                showRomaji = showRomaji,
                                palette = palette,
                                listState = lyricsListState,
                                onLyricClick = { playerController.seekTo(it) },
                                onCollapseLyrics = { goToCover() },
                                isCopyMode = isLyricCopyMode,
                                selectedIndices = selectedLyricIndices,
                                onEnterCopyMode = { idx ->
                                    isLyricCopyMode = true
                                    selectedLyricIndices = setOf(idx)
                                },
                                onToggleSelectLine = { idx ->
                                    selectedLyricIndices = if (idx in selectedLyricIndices) {
                                        selectedLyricIndices - idx
                                    } else {
                                        selectedLyricIndices + idx
                                    }
                                },
                                onSelectAll = {
                                    selectedLyricIndices = if (selectedLyricIndices.size == lyricResult.lines.size) {
                                        emptySet()
                                    } else {
                                        lyricResult.lines.indices.toSet()
                                    }
                                },
                                onCopySelected = {
                                    val text = formatLyricsForCopy(
                                        lines = lyricResult.lines,
                                        selectedIndices = selectedLyricIndices,
                                        includeTranslation = showTranslation && lyricResult.hasTranslation,
                                        includeRomaji = showRomaji && lyricResult.hasRomaji
                                    )
                                    if (copyOriginalTextToClipboard(context, "歌词", text, "已复制 ${selectedLyricIndices.size} 句歌词")) {
                                        isLyricCopyMode = false
                                        selectedLyricIndices = emptySet()
                                    }
                                }
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    ProgressBarBlock()
                    CollapsibleControlsAndToolbarBlock(10.dp)
                    val lyricCopyBottomSpacer by animateDpAsState(
                        targetValue = if (isLyricCopyMode) 8.dp else 0.dp,
                        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                        label = "LyricCopyBottomSpacer"
                    )
                    if (lyricCopyBottomSpacer > 0.dp) {
                        Spacer(Modifier.height(lyricCopyBottomSpacer))
                    }
                }
            }
        }

        // ── 封面覆层 (仅在 Portrait 模式下显示：Canvas / 内嵌 MV 态编排退场，歌词展开时始终保留顶部小封面) ──
        if (!isLandscape && largeCoverSizePx > 0f && miniCoverTopLeft != Offset.Zero) {
            val hideLargeCover = p < 0.05f && visualMode != PlayerVisualMode.AUDIO_COVER
            val coverLayerAlpha by animateFloatAsState(
                targetValue = if (hideLargeCover) 0f else 1f,
                animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
                label = "PlayerCoverLayerAlpha"
            )
            val coverLayerScaleX by animateFloatAsState(
                targetValue = when {
                    !hideLargeCover -> 1f
                    visualMode == PlayerVisualMode.INLINE_MV -> 1.20f
                    else -> 1.08f
                },
                animationSpec = spring(
                    dampingRatio = 0.82f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "PlayerCoverLayerScaleX"
            )
            val coverLayerScaleY by animateFloatAsState(
                targetValue = when {
                    !hideLargeCover -> 1f
                    visualMode == PlayerVisualMode.INLINE_MV -> 0.76f
                    else -> 1.08f
                },
                animationSpec = spring(
                    dampingRatio = 0.82f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "PlayerCoverLayerScaleY"
            )
            val isCoverInteractive = coverLayerAlpha > 0.5f

            if (coverLayerAlpha > 0.005f) {
                Box(
                    modifier = Modifier
                        .absoluteOffset {
                            IntOffset(coverX.roundToInt(), coverY.roundToInt())
                        }
                        .size(with(density) { coverW.toDp() })
                        .graphicsLayer {
                            alpha = coverLayerAlpha
                            scaleX = coverLayerScaleX
                            scaleY = coverLayerScaleY
                        }
                        .clip(RoundedCornerShape(cornerDp))
                        .background(palette.secondaryButtonContainer)
                        .then(
                            when {
                                !isCoverInteractive -> Modifier
                                p >= 0.5f -> Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    goToCover()
                                }
                                !isQueueOpen && !coverUrl.isNullOrBlank() -> Modifier.combinedClickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {},
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onLongPressCover()
                                    }
                                )
                                else -> Modifier
                            }
                        )
                        .testTag("player_album_cover")
                ) {
                    if (coverUrl != null) {
                        AsyncImage(
                            model = coverUrl,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(
                                painter = androidx.compose.ui.res.painterResource(id = Akari.NCM.player.R.drawable.ic_ame_status),
                                contentDescription = null,
                                tint = palette.onSecondaryButton,
                                modifier = Modifier.size(with(density) { (coverW * 0.45f).toDp() })
                            )
                        }
                    }
                }
            }
        }
            }
        )
    }
}

@Composable
private fun SpotifySwitchModePill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color(0xBD121216),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.20f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun PortraitInlineMvStage(
    dynamicBgController: PlayerDynamicBgController,
    dynamicBgState: Akari.NCM.player.player.video.DynamicBgUiState?,
    coverUrl: String?,
    palette: PlayerExpressivePalette,
    onOpenFullscreen: () -> Unit
) {
    val density = LocalDensity.current
    val horizontalBleedPx = with(density) { 24.dp.roundToPx() }
    var textureRef by remember { mutableStateOf<TextureView?>(null) }
    var viewWidthPx by remember { mutableIntStateOf(0) }
    var viewHeightPx by remember { mutableIntStateOf(0) }

    DisposableEffect(dynamicBgController) {
        onDispose {
            textureRef?.let { dynamicBgController.detachInlineMvTextureView(it) }
        }
    }

    val isRendered = dynamicBgState?.isInlineMvFirstFrameRendered == true
    val isLoading = dynamicBgState?.isInlineMvLoading == true
    val errorText = dynamicBgState?.inlineMvError
    val resolutionLabel = remember(dynamicBgState?.inlineMvResolution, isLoading) {
        val res = dynamicBgState?.inlineMvResolution ?: 0
        when {
            res > 0 -> "${res}P · 音画同步"
            isLoading -> "正在加载 MV..."
            else -> "官方 MV · 音画同步"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("player_inline_mv_stage"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // ── 全出血 16:9 横屏视频框（左右撑满屏幕边缘）──
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .layout { measurable, constraints ->
                    if (constraints.hasBoundedWidth) {
                        val expandedWidth = constraints.maxWidth + horizontalBleedPx * 2
                        val placeable = measurable.measure(
                            constraints.copy(
                                minWidth = expandedWidth,
                                maxWidth = expandedWidth
                            )
                        )
                        layout(constraints.maxWidth, placeable.height) {
                            placeable.placeRelative(-horizontalBleedPx, 0)
                        }
                    } else {
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, placeable.height) {
                            placeable.placeRelative(0, 0)
                        }
                    }
                }
                .aspectRatio(16f / 9f)
                .background(Color.Black)
                .testTag("player_inline_mv_surface")
        ) {
            if (!isRendered && !coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = coverUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alpha = 0.28f,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(18.dp)
                )
            }

            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).also { tv ->
                        tv.isOpaque = false
                        textureRef = tv
                        dynamicBgController.attachInlineMvTextureView(tv)
                    }
                },
                update = { tv ->
                    val vw = dynamicBgState?.videoWidth ?: 0
                    val vh = dynamicBgState?.videoHeight ?: 0
                    val w = tv.width.takeIf { it > 0 } ?: viewWidthPx
                    val h = tv.height.takeIf { it > 0 } ?: viewHeightPx
                    if (vw > 0 && vh > 0 && w > 0 && h > 0) {
                        applyDynamicBgMatrix(tv, vw, vh, w, h, DynamicBgFillMode.FIT_WITH_BLUR)
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { sz ->
                        viewWidthPx = sz.width
                        viewHeightPx = sz.height
                    }
                    .graphicsLayer { alpha = if (isRendered) 1f else 0f }
            )

            if (errorText != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = errorText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.88f),
                        textAlign = TextAlign.Center
                    )
                    SpotifySwitchModePill(
                        label = "重试加载",
                        icon = Icons.Rounded.Refresh,
                        onClick = { dynamicBgController.retryInlineMv() },
                        modifier = Modifier.testTag("btn_inline_mv_retry")
                    )
                }
            } else if (isLoading || !isRendered) {
                CircularProgressIndicator(
                    color = palette.primaryButtonContainer,
                    strokeWidth = 3.dp,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(34.dp)
                )
            }

            // 右下角「⤢」横屏全屏展开按钮（无缝接力进入 MvPlayerActivity 横屏）
            Surface(
                onClick = onOpenFullscreen,
                shape = CircleShape,
                color = Color(0xA6000000),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
                    .size(38.dp)
                    .testTag("btn_inline_mv_fullscreen")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.OpenInFull,
                        contentDescription = "横屏全屏播放 MV",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Text(
            text = resolutionLabel,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White.copy(alpha = 0.62f),
            maxLines = 1
        )
    }
}

@Composable
private fun FullScreenCoverOverlay(
    visible: Boolean,
    coverUrl: String?,
    trackTitle: String?,
    trackArtist: String?,
    palette: PlayerExpressivePalette,
    onDismiss: () -> Unit
) {
    AnimatedVisibility(
        visible = visible && !coverUrl.isNullOrBlank(),
        enter = fadeIn(tween(220)) + scaleIn(
            initialScale = 0.94f,
            animationSpec = tween(220, easing = FastOutSlowInEasing)
        ),
        exit = fadeOut(tween(180)) + scaleOut(
            targetScale = 0.94f,
            animationSpec = tween(180, easing = FastOutSlowInEasing)
        )
    ) {
        val rawUrl = coverUrl ?: return@AnimatedVisibility
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val view = LocalView.current
        val systemBarController = LocalSystemBarAppearanceController.current

        if (!view.isInEditMode) {
            if (systemBarController != null) {
                DisposableEffect(systemBarController) {
                    systemBarController.setOverride(
                        key = "player_fullscreen_cover",
                        isLightStatusBars = false,
                        isLightNavigationBars = false
                    )
                    onDispose {
                        systemBarController.clearOverride("player_fullscreen_cover")
                    }
                }
            } else {
                SideEffect {
                    val window = (view.context as? Activity)?.window ?: return@SideEffect
                    val insetsController = WindowCompat.getInsetsController(window, view)
                    insetsController.isAppearanceLightStatusBars = false
                    insetsController.isAppearanceLightNavigationBars = false
                }
            }
        }

        BackHandler(enabled = true) {
            onDismiss()
        }

        val maxResCoverUrl = remember(rawUrl) {
            CoverImageHelper.resolveMaxResolutionCoverUrl(rawUrl) ?: rawUrl
        }
        var isHighResLoading by remember(maxResCoverUrl) { mutableStateOf(true) }
        var loadedDimensions by remember(maxResCoverUrl) { mutableStateOf<Pair<Int, Int>?>(null) }
        var isSaving by remember { mutableStateOf(false) }
        var zoomScale by remember(maxResCoverUrl) { mutableFloatStateOf(1f) }
        var panOffset by remember(maxResCoverUrl) { mutableStateOf(Offset.Zero) }

        val maxResRequest = remember(context, maxResCoverUrl) {
            ImageRequest.Builder(context)
                .data(maxResCoverUrl)
                .size(Size(4096, 4096))
                .precision(Precision.INEXACT)
                .crossfade(true)
                .build()
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.95f))
                .pointerInput(maxResCoverUrl) {
                    detectTapGestures(
                        onTap = {
                            if (zoomScale <= 1.05f) {
                                onDismiss()
                            } else {
                                zoomScale = 1f
                                panOffset = Offset.Zero
                            }
                        },
                        onDoubleTap = {
                            if (zoomScale > 1.05f) {
                                zoomScale = 1f
                                panOffset = Offset.Zero
                            } else {
                                zoomScale = 2.2f
                            }
                        }
                    )
                }
                .pointerInput(maxResCoverUrl) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (zoomScale * zoom).coerceIn(1f, 4f)
                        zoomScale = nextScale
                        panOffset = if (nextScale > 1.01f) {
                            Offset(panOffset.x + pan.x, panOffset.y + pan.y)
                        } else {
                            Offset.Zero
                        }
                    }
                }
                .testTag("fullscreen_cover_overlay")
        ) {
            // ── 中央全屏封面原图（先显示已缓存封面避免黑屏闪烁，加载完成后切换为最大分辨率原图）──
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoomScale
                        scaleY = zoomScale
                        translationX = panOffset.x
                        translationY = panOffset.y
                    },
                contentAlignment = Alignment.Center
            ) {
                if (isHighResLoading && rawUrl != maxResCoverUrl) {
                    AsyncImage(
                        model = rawUrl,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                }
                AsyncImage(
                    model = maxResRequest,
                    contentDescription = trackTitle?.let { "$it 专辑封面" } ?: "专辑封面",
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("fullscreen_cover_image"),
                    contentScale = ContentScale.Fit,
                    onSuccess = { state ->
                        isHighResLoading = false
                        val d = state.result.drawable
                        if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                            loadedDimensions = d.intrinsicWidth to d.intrinsicHeight
                        }
                    },
                    onError = {
                        isHighResLoading = false
                    }
                )
            }

            // ── 顶部信息与关闭栏 ──
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    if (!trackTitle.isNullOrBlank()) {
                        Text(
                            text = trackTitle,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val subtitle = buildString {
                        if (!trackArtist.isNullOrBlank()) append(trackArtist)
                        val dim = loadedDimensions
                        if (dim != null) {
                            if (isNotEmpty()) append(" · ")
                            append("${dim.first} × ${dim.second}")
                        } else if (isHighResLoading) {
                            if (isNotEmpty()) append(" · ")
                            append("正在加载原图...")
                        }
                    }
                    if (subtitle.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = subtitle,
                            fontSize = 12.sp,
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("fullscreen_cover_resolution_text")
                        )
                    }
                }

                Spacer(Modifier.width(12.dp))

                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.16f),
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("btn_close_fullscreen_cover")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭封面预览",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            // ── 底部操作栏（加载提示 + 保存原图封面按钮）──
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))
                        )
                    )
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isHighResLoading) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                        Text(
                            text = "正在加载最高分辨率封面...",
                            fontSize = 12.sp,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                    }
                }

                Surface(
                    onClick = {
                        if (!isSaving) {
                            isSaving = true
                            scope.launch {
                                val result = CoverImageHelper.saveCoverToGallery(
                                    context = context,
                                    coverUrl = rawUrl,
                                    title = trackTitle,
                                    artist = trackArtist
                                )
                                isSaving = false
                                val toastText = result.fold(
                                    onSuccess = { info ->
                                        if (info.width > 0 && info.height > 0) {
                                            "已保存封面 (${info.width}×${info.height}) 至相册"
                                        } else {
                                            "已保存封面至相册"
                                        }
                                    },
                                    onFailure = { err ->
                                        "保存封面失败: ${err.message ?: "未知错误"}"
                                    }
                                )
                                Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    shape = RoundedCornerShape(24.dp),
                    color = palette.primaryButtonContainer,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_save_fullscreen_cover")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = palette.onPrimaryButton
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = "保存封面",
                                tint = palette.onPrimaryButton,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isSaving) "保存中..." else "保存封面",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.onPrimaryButton
                        )
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 隔离高频进度/平滑时钟的子组件，防止整页 PlayerMainContentView（封面、按钮、模糊背景）随播放进度高频重组
// ─────────────────────────────────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerProgressBarSection(
    playerState: PlayerState,
    playerController: PlayerController,
    currentTrack: PlayableMedia?,
    durationMs: Long,
    palette: PlayerExpressivePalette,
    matchedQualityBadge: AudioQualityBadge? = null,
    canControlQuality: Boolean = false,
    onQualityBadgeClick: () -> Unit = {},
    activeMvId: Long = 0L,
    isInlineMvActive: Boolean = false,
    onWatchMvClick: () -> Unit = {}
) {
    val positionMs by playerState.currentPositionMs.collectAsState()
    val audioFormatInfo by playerState.audioFormatInfo.collectAsState()
    var isDragging by remember(currentTrack?.id) { mutableStateOf(false) }
    var dragPositionMs by remember(currentTrack?.id) { mutableStateOf(0L) }

    val effectivePosition = if (isDragging) dragPositionMs else positionMs
    val sliderProgress =
        if (durationMs > 0) (effectivePosition.toFloat() / durationMs).coerceIn(0f, 1f)
        else 0f
    val badgeLabel = remember(matchedQualityBadge, audioFormatInfo, canControlQuality) {
        AudioQualityClassifier.formatDisplayLabel(matchedQualityBadge, audioFormatInfo)
            ?: if (canControlQuality) "音质" else null
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        if (LocalGlasmioEnabled.current && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AmeSlider(
                value = sliderProgress,
                onValueChange = { pct ->
                    if (durationMs > 0L) {
                        isDragging = true
                        dragPositionMs = (pct * durationMs).toLong().coerceIn(0L, durationMs)
                    }
                },
                onValueChangeFinished = {
                    if (isDragging && durationMs > 0L) {
                        isDragging = false
                        playerController.seekTo(dragPositionMs)
                    } else {
                        isDragging = false
                    }
                },
                valueRange = 0f..1f,
                activeTrackColor = palette.sliderActiveColor,
                inactiveTrackColor = palette.sliderInactiveColor,
                useParentBackdrop = true,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            val progressSliderState = remember { SliderState(value = sliderProgress) }
            progressSliderState.value = sliderProgress
            Slider(
                state = progressSliderState,
                onValueChange = { pct ->
                    if (durationMs > 0L) {
                        isDragging = true
                        dragPositionMs = (pct * durationMs).toLong().coerceIn(0L, durationMs)
                    }
                },
                onValueChangeFinished = {
                    if (isDragging && durationMs > 0L) {
                        isDragging = false
                        playerController.seekTo(dragPositionMs)
                    } else {
                        isDragging = false
                    }
                },
                thumb = {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = palette.sliderActiveColor,
                        modifier = Modifier.size(width = 18.dp, height = 22.dp)
                    ) {}
                },
                track = { sliderState ->
                    SliderDefaults.Track(
                        sliderState = sliderState,
                        colors = SliderDefaults.colors(
                            activeTrackColor = palette.sliderActiveColor,
                            inactiveTrackColor = palette.sliderInactiveColor
                        ),
                        drawStopIndicator = null,
                        thumbTrackGapSize = 2.dp,
                        trackInsideCornerSize = 6.dp
                    )
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                formatTime(effectivePosition),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.playedLyricColor
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (badgeLabel != null) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = palette.secondaryButtonContainer.copy(alpha = 0.65f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .then(
                                    if (canControlQuality) {
                                        Modifier.clickable(onClick = onQualityBadgeClick)
                                    } else {
                                        Modifier
                                    }
                                )
                                .testTag("player_progress_quality_badge")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = badgeLabel,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.secondaryTextColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (canControlQuality) {
                                    Icon(
                                        imageVector = Icons.Rounded.KeyboardArrowDown,
                                        contentDescription = "切换播放音质",
                                        tint = palette.secondaryTextColor,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }
                        }
                    }
                    if (activeMvId > 0L) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (isInlineMvActive) {
                                palette.primaryButtonContainer
                            } else {
                                palette.secondaryButtonContainer.copy(alpha = 0.72f)
                            },
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onWatchMvClick)
                                .testTag("player_progress_mv_badge")
                        ) {
                            Text(
                                text = "MV",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (isInlineMvActive) {
                                    palette.onPrimaryButton
                                } else {
                                    palette.secondaryTextColor
                                },
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
            Text(
                formatTime(durationMs),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = palette.secondaryTextColor
            )
        }
    }
}

@Composable
private fun PlayerCurrentLyricSection(
    playerState: PlayerState,
    isPlaying: Boolean,
    durationMs: Long,
    lyricResult: LyricResult,
    showTranslation: Boolean,
    showRomaji: Boolean,
    palette: PlayerExpressivePalette,
    align: Alignment.Horizontal
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp),
        contentAlignment = if (align == Alignment.CenterHorizontally) Alignment.Center else Alignment.CenterStart
    ) {
        if (lyricResult.lines.isEmpty()) {
            Text(
                "暂无歌词 / 纯音乐",
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = palette.unplayedLyricColor,
                textAlign = if (align == Alignment.CenterHorizontally) TextAlign.Center else TextAlign.Start
            )
        } else {
            val positionMs by playerState.currentPositionMs.collectAsState()
            val smoothPositionState = rememberSmoothPosition(
                positionMs = positionMs,
                isPlaying = isPlaying,
                durationMs = durationMs,
                enabled = isPlaying && lyricResult.lines.isNotEmpty()
            )
            val currentLineIndex by remember(lyricResult.lines) {
                derivedStateOf {
                    findActiveLyricLineIndex(lyricResult.lines, smoothPositionState.value)
                }
            }
            val currentLyricLine = lyricResult.lines.getOrNull(currentLineIndex)
            if (currentLyricLine != null) {
                val nextLyricLineTimeMs = lyricResult.lines.getOrNull(currentLineIndex + 1)?.timeMs
                val fallbackDur = if (nextLyricLineTimeMs != null && nextLyricLineTimeMs > currentLyricLine.timeMs) {
                    (nextLyricLineTimeMs - currentLyricLine.timeMs).coerceIn(800L, 10000L)
                } else 3600L

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = align,
                    verticalArrangement = Arrangement.Center
                ) {
                    WordByWordLyricView(
                        line = currentLyricLine,
                        positionProvider = { smoothPositionState.value },
                        fontSize = 22.sp,
                        lineHeight = 30.sp,
                        activeColor = palette.playedLyricColor,
                        inactiveColor = palette.unplayedLyricColor,
                        horizontalAlignment = align,
                        hasWordTimestamps = lyricResult.hasWordTimestamps && currentLyricLine.hasWordTimestamps,
                        fallbackLineDurationMs = fallbackDur
                    )
                    AnimatedVisibility(
                        visible = showTranslation && !currentLyricLine.translation.isNullOrBlank(),
                        enter = fadeIn(animationSpec = tween(450, easing = FastOutSlowInEasing)) +
                            expandVertically(
                                animationSpec = tween(450, easing = FastOutSlowInEasing),
                                clip = false,
                                expandFrom = Alignment.Top
                            ),
                        exit = fadeOut(animationSpec = tween(450, easing = FastOutSlowInEasing)) +
                            shrinkVertically(
                                animationSpec = tween(450, easing = FastOutSlowInEasing),
                                clip = false,
                                shrinkTowards = Alignment.Top
                            )
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = align
                        ) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = currentLyricLine.translation?.trim().orEmpty(),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.playedLyricColor,
                                textAlign = if (align == Alignment.CenterHorizontally) TextAlign.Center else TextAlign.Start,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    AnimatedVisibility(
                        visible = showRomaji && !currentLyricLine.romaji.isNullOrBlank(),
                        enter = fadeIn(animationSpec = tween(450, easing = FastOutSlowInEasing)) +
                            expandVertically(
                                animationSpec = tween(450, easing = FastOutSlowInEasing),
                                clip = false,
                                expandFrom = Alignment.Top
                            ),
                        exit = fadeOut(animationSpec = tween(450, easing = FastOutSlowInEasing)) +
                            shrinkVertically(
                                animationSpec = tween(450, easing = FastOutSlowInEasing),
                                clip = false,
                                shrinkTowards = Alignment.Top
                            )
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = align
                        ) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = currentLyricLine.romaji?.trim().orEmpty(),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Normal,
                                color = palette.secondaryTextColor,
                                textAlign = if (align == Alignment.CenterHorizontally) TextAlign.Center else TextAlign.Start,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerShortLandscapeLyricSection(
    playerState: PlayerState,
    isPlaying: Boolean,
    durationMs: Long,
    lyricResult: LyricResult,
    showTranslation: Boolean,
    showRomaji: Boolean,
    palette: PlayerExpressivePalette,
    fixedLineHeight: androidx.compose.ui.unit.Dp,
    maxLinesCount: Int,
    onClickExpand: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(fixedLineHeight * maxLinesCount)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClickExpand
            ),
        contentAlignment = Alignment.Center
    ) {
        if (lyricResult.lines.isEmpty()) {
            Text(
                "暂无歌词 / 纯音乐",
                fontSize = 16.sp,
                color = palette.unplayedLyricColor
            )
        } else {
            val positionMs by playerState.currentPositionMs.collectAsState()
            val smoothPositionState = rememberSmoothPosition(
                positionMs = positionMs,
                isPlaying = isPlaying,
                durationMs = durationMs,
                enabled = isPlaying && lyricResult.lines.isNotEmpty()
            )
            val currentLineIndex by remember(lyricResult.lines) {
                derivedStateOf {
                    findActiveLyricLineIndex(lyricResult.lines, smoothPositionState.value)
                }
            }
            val actualCurrent = maxOf(0, currentLineIndex)
            val start = maxOf(0, actualCurrent - (maxLinesCount - 1) / 2)
            val end = minOf(maxOf(0, lyricResult.lines.size - 1), start + maxLinesCount - 1)
            val adjStart = maxOf(0, end - maxLinesCount + 1)
            val linesToShow = lyricResult.lines.slice(adjStart..end)

            Column(
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                linesToShow.forEachIndexed { i, line ->
                    val lineGlobalIndex = adjStart + i
                    val isSelected = lineGlobalIndex == actualCurrent
                    val isPlayedLine = lineGlobalIndex < actualCurrent
                    val lineColor = if (isPlayedLine) palette.playedLyricColor else palette.unplayedLyricColor

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(fixedLineHeight),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        if (isSelected) {
                            val nextLineMs = lyricResult.lines.getOrNull(lineGlobalIndex + 1)?.timeMs
                            val fallbackDur = if (nextLineMs != null && nextLineMs > line.timeMs) {
                                (nextLineMs - line.timeMs).coerceIn(800L, 10000L)
                            } else 3600L
                            WordByWordLyricView(
                                line = line,
                                positionProvider = { smoothPositionState.value },
                                fontSize = 21.sp,
                                lineHeight = 27.sp,
                                activeColor = palette.playedLyricColor,
                                inactiveColor = palette.unplayedLyricColor,
                                horizontalAlignment = Alignment.CenterHorizontally,
                                hasWordTimestamps = lyricResult.hasWordTimestamps && line.hasWordTimestamps,
                                fallbackLineDurationMs = fallbackDur
                            )
                        } else {
                            Text(
                                text = if (line.text.isBlank()) "..." else line.text.trim(),
                                fontSize = 18.sp,
                                fontWeight = if (isPlayedLine) FontWeight.SemiBold else FontWeight.Medium,
                                color = lineColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (showTranslation && !line.translation.isNullOrBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = line.translation.trim(),
                                fontSize = if (isSelected) 15.sp else 13.sp,
                                color = if (isSelected || isPlayedLine) palette.playedLyricColor else palette.unplayedLyricColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (showRomaji && !line.romaji.isNullOrBlank()) {
                            Spacer(Modifier.height(1.dp))
                            Text(
                                text = line.romaji.trim(),
                                fontSize = if (isSelected) 13.sp else 11.sp,
                                color = palette.secondaryTextColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerLiveFullLyricsSection(
    modifier: Modifier = Modifier,
    playerState: PlayerState,
    isPlaying: Boolean,
    durationMs: Long,
    lyricResult: LyricResult,
    showTranslation: Boolean,
    showRomaji: Boolean,
    palette: PlayerExpressivePalette,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onLyricClick: (Long) -> Unit,
    onCollapseLyrics: () -> Unit = {},
    isCopyMode: Boolean = false,
    selectedIndices: Set<Int> = emptySet(),
    onEnterCopyMode: (Int) -> Unit = {},
    onToggleSelectLine: (Int) -> Unit = {},
    onSelectAll: () -> Unit = {},
    onCopySelected: () -> Unit = {}
) {
    val hasLyrics = lyricResult.lines.isNotEmpty()
    val positionMs by playerState.currentPositionMs.collectAsState()
    val smoothPositionState = rememberSmoothPosition(
        positionMs = positionMs,
        isPlaying = isPlaying,
        durationMs = durationMs,
        enabled = isPlaying && hasLyrics
    )
    val currentLineIndex by remember(lyricResult.lines, hasLyrics) {
        derivedStateOf {
            if (!hasLyrics) -1 else findActiveLyricLineIndex(lyricResult.lines, smoothPositionState.value)
        }
    }
    SaltFullLyricsView(
        modifier = modifier,
        lyricResult = lyricResult,
        currentIndex = currentLineIndex,
        positionProvider = { smoothPositionState.value },
        showTranslation = showTranslation,
        showRomaji = showRomaji,
        palette = palette,
        listState = listState,
        onLyricClick = onLyricClick,
        onCollapseLyrics = onCollapseLyrics,
        isCopyMode = isCopyMode,
        selectedIndices = selectedIndices,
        onEnterCopyMode = onEnterCopyMode,
        onToggleSelectLine = onToggleSelectLine,
        onSelectAll = onSelectAll,
        onCopySelected = onCopySelected
    )
}

/**
 * O(log N) 二分查找当前时间点对应的歌词行索引，避免每帧 O(N) 线性遍历。
 */
private fun findActiveLyricLineIndex(lines: List<Akari.NCM.player.core.LyricLine>, positionMs: Long): Int {
    if (lines.isEmpty()) return -1
    var low = 0
    var high = lines.lastIndex
    var ans = 0
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (lines[mid].timeMs <= positionMs) {
            ans = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return ans
}

internal const val LYRIC_MANUAL_SCROLL_RESUME_DELAY_MS = 10_000L

// ─────────────────────────────────────────────────────────────────────────────
// 全屏歌词视图：
// - 已播放歌词（前序歌词行 index < currentIndex 与当前行已播放部分）使用强调色 palette.playedLyricColor
// - 未播放歌词（后续歌词行 index > currentIndex 与当前行未播放部分）使用纯黑或纯白 palette.unplayedLyricColor
// - 手动拖动时不自动滚动，松手且惯性停止 10 秒后自动回到当前播放位置
// - 长按歌词进入歌词复制模式：禁用自动滚动、左侧显示复选框、底部提供复制操作栏
// ─────────────────────────────────────────────────────────────────────────────
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SaltFullLyricsView(
    modifier: Modifier = Modifier,
    lyricResult: LyricResult,
    currentIndex: Int,
    positionProvider: () -> Long,
    showTranslation: Boolean,
    showRomaji: Boolean,
    palette: PlayerExpressivePalette,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onLyricClick: (Long) -> Unit,
    onCollapseLyrics: () -> Unit = {},
    isCopyMode: Boolean = false,
    selectedIndices: Set<Int> = emptySet(),
    onEnterCopyMode: (Int) -> Unit = {},
    onToggleSelectLine: (Int) -> Unit = {},
    onSelectAll: () -> Unit = {},
    onCopySelected: () -> Unit = {}
) {
    val haptic = LocalHapticFeedback.current
    var isInitialScroll by remember(lyricResult.lines) { mutableStateOf(true) }
    var lastScrolledIndex by remember(lyricResult.lines) { mutableIntStateOf(-1) }
    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    var isUserScrollHoldActive by remember(lyricResult.lines) { mutableStateOf(false) }
    var userReleaseTick by remember(lyricResult.lines) { mutableIntStateOf(0) }
    val hasWordTimestamps = remember(lyricResult) { lyricResult.hasWordTimestamps }

    // 监听手动拖动状态：拖动期间保持锁定不自动滚动；松手并停止惯性滑动 10 秒后恢复自动滚动
    LaunchedEffect(isDragged, isCopyMode) {
        if (isCopyMode) return@LaunchedEffect
        if (isDragged) {
            isUserScrollHoldActive = true
        } else if (isUserScrollHoldActive) {
            snapshotFlow { listState.isScrollInProgress }.first { !it }
            delay(LYRIC_MANUAL_SCROLL_RESUME_DELAY_MS)
            isUserScrollHoldActive = false
            userReleaseTick++
        }
    }

    LaunchedEffect(
        currentIndex,
        showTranslation,
        showRomaji,
        isDragged,
        isUserScrollHoldActive,
        isCopyMode,
        userReleaseTick,
        listState.layoutInfo.viewportSize.height
    ) {
        if (currentIndex < 0 || lyricResult.lines.isEmpty()) return@LaunchedEffect
        val containerHeight = listState.layoutInfo.viewportSize.height
        if (containerHeight <= 0) return@LaunchedEffect

        if (isCopyMode || isDragged || isUserScrollHoldActive) return@LaunchedEffect

        suspend fun centerItem(index: Int, animate: Boolean) {
            var layoutInfo = listState.layoutInfo
            var viewportHeight = layoutInfo.viewportSize.height
            if (viewportHeight <= 0) return

            var target = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
            if (target == null) {
                listState.scrollToItem(index)
                delay(30)
                layoutInfo = listState.layoutInfo
                viewportHeight = layoutInfo.viewportSize.height
                target = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
            }

            if (target != null && viewportHeight > 0) {
                val itemTopInViewport = target.offset + layoutInfo.beforeContentPadding
                val itemCenterInViewport = itemTopInViewport + (target.size / 2f)
                val viewportCenter = viewportHeight / 2f
                val delta = itemCenterInViewport - viewportCenter

                if (kotlin.math.abs(delta) > 1f) {
                    if (animate) {
                        listState.animateScrollBy(
                            value = delta,
                            animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing)
                        )
                    } else {
                        listState.scrollBy(delta)
                    }
                }
            }
        }

        if (isInitialScroll) {
            centerItem(currentIndex, animate = false)
            isInitialScroll = false
            lastScrolledIndex = currentIndex
        } else {
            centerItem(currentIndex, animate = true)
            lastScrolledIndex = currentIndex
        }
    }

    Column(modifier = modifier) {
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clickable(
                    enabled = !isCopyMode,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onCollapseLyrics
                )
                .testTag("expanded_lyrics_blank_area")
        ) {
            val halfHeight = maxHeight / 2
            val maxTextWidth = (maxWidth - if (isCopyMode) 76.dp else 64.dp).coerceAtLeast(120.dp)
            if (lyricResult.lines.isEmpty()) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clickable(
                            enabled = !isCopyMode,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onCollapseLyrics
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "暂无歌词",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.unplayedLyricColor
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            compositingStrategy = CompositingStrategy.Offscreen
                            alpha = 0.99f
                        }
                        .drawWithContent {
                            drawContent()
                            val fadePx = 96.dp.toPx()
                            drawRect(
                                brush = Brush.verticalGradient(
                                    listOf(Color.Black, Color.Transparent),
                                    startY = 0f, endY = fadePx
                                ),
                                blendMode = BlendMode.DstOut
                            )
                            drawRect(
                                brush = Brush.verticalGradient(
                                    listOf(Color.Transparent, Color.Black),
                                    startY = size.height - fadePx, endY = size.height
                                ),
                                blendMode = BlendMode.DstOut
                            )
                        },
                    contentPadding = PaddingValues(top = halfHeight, bottom = halfHeight),
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    itemsIndexed(lyricResult.lines) { index, line ->
                        val isSelected = index == currentIndex
                        val isPlayedLine = index < currentIndex
                        val isCopySelected = index in selectedIndices

                        // 已播放的前序歌词使用强调色，未播放的后续歌词使用纯黑或纯白
                        val nonSelectedLineColor = if (isPlayedLine) {
                            palette.playedLyricColor
                        } else {
                            palette.unplayedLyricColor
                        }

                        // 外层行容器：非复制模式点击空白区域收起歌词；复制模式点击整行切换勾选
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isCopyMode && isCopySelected) {
                                        palette.secondaryButtonContainer.copy(alpha = 0.32f)
                                    } else {
                                        Color.Transparent
                                    }
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {
                                        if (isCopyMode) {
                                            onToggleSelectLine(index)
                                        } else {
                                            onCollapseLyrics()
                                        }
                                    }
                                )
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AnimatedVisibility(
                                visible = isCopyMode,
                                enter = fadeIn(tween(180)) + expandHorizontally(tween(180)),
                                exit = fadeOut(tween(180)) + shrinkHorizontally(tween(180))
                            ) {
                                Checkbox(
                                    checked = isCopySelected,
                                    onCheckedChange = { onToggleSelectLine(index) },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = palette.primaryButtonContainer,
                                        checkmarkColor = palette.onPrimaryButton,
                                        uncheckedColor = palette.secondaryTextColor
                                    ),
                                    modifier = Modifier
                                        .padding(end = 4.dp)
                                        .testTag("lyric_copy_checkbox_$index")
                                )
                            }

                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                // 内层歌词文字容器：非复制模式点击跳转进度、长按进入复制模式；复制模式点击切换选中
                                Column(
                                    modifier = Modifier
                                        .widthIn(max = maxTextWidth)
                                        .wrapContentWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .combinedClickable(
                                            onClick = {
                                                if (isCopyMode) {
                                                    onToggleSelectLine(index)
                                                } else {
                                                    isUserScrollHoldActive = false
                                                    onLyricClick(line.timeMs)
                                                }
                                            },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                if (!isCopyMode) {
                                                    onEnterCopyMode(index)
                                                } else {
                                                    onToggleSelectLine(index)
                                                }
                                            }
                                        )
                                        .padding(vertical = 4.dp, horizontal = 8.dp)
                                        .testTag("expanded_lyric_line_$index"),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        if (isSelected) {
                                            val nextLineMs = lyricResult.lines.getOrNull(index + 1)?.timeMs
                                            val fallbackDur = if (nextLineMs != null && nextLineMs > line.timeMs) {
                                                (nextLineMs - line.timeMs).coerceIn(800L, 10000L)
                                            } else 3600L

                                            WordByWordLyricView(
                                                line = line,
                                                positionProvider = positionProvider,
                                                fontSize = 22.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                lineHeight = 30.sp,
                                                activeColor = palette.playedLyricColor,
                                                inactiveColor = palette.unplayedLyricColor,
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                hasWordTimestamps = hasWordTimestamps && line.hasWordTimestamps,
                                                fallbackLineDurationMs = fallbackDur
                                            )
                                        } else {
                                            Text(
                                                text = line.text.trim(),
                                                fontSize = 18.sp,
                                                fontWeight = if (isPlayedLine) FontWeight.SemiBold else FontWeight.Medium,
                                                color = nonSelectedLineColor,
                                                lineHeight = 26.sp,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    }

                                    AnimatedVisibility(
                                        visible = showTranslation && !line.translation.isNullOrBlank(),
                                        enter = fadeIn(animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing)) +
                                            expandVertically(
                                                animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing),
                                                clip = false,
                                                expandFrom = Alignment.Top
                                            ),
                                        exit = fadeOut(animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing)) +
                                            shrinkVertically(
                                                animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing),
                                                clip = false,
                                                shrinkTowards = Alignment.Top
                                            )
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                text = line.translation?.trim().orEmpty(),
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = if (isSelected || isPlayedLine) palette.playedLyricColor else palette.unplayedLyricColor,
                                                lineHeight = 20.sp,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    }

                                    AnimatedVisibility(
                                        visible = showRomaji && !line.romaji.isNullOrBlank(),
                                        enter = fadeIn(animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing)) +
                                            expandVertically(
                                                animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing),
                                                clip = false,
                                                expandFrom = Alignment.Top
                                            ),
                                        exit = fadeOut(animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing)) +
                                            shrinkVertically(
                                                animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing),
                                                clip = false,
                                                shrinkTowards = Alignment.Top
                                            )
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                text = line.romaji?.trim().orEmpty(),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Normal,
                                                color = palette.secondaryTextColor,
                                                lineHeight = 18.sp,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = isCopyMode,
            enter = fadeIn(tween(180)) + expandVertically(tween(180)),
            exit = fadeOut(tween(180)) + shrinkVertically(tween(180))
        ) {
            val allSelected = lyricResult.lines.isNotEmpty() && selectedIndices.size == lyricResult.lines.size
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.cardSurfaceColor.copy(alpha = 0.92f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .testTag("lyric_copy_action_bar")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "已选 ${selectedIndices.size} 句",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.primaryTextColor
                        )
                        Spacer(Modifier.width(10.dp))
                        Surface(
                            onClick = onSelectAll,
                            shape = RoundedCornerShape(12.dp),
                            color = palette.secondaryButtonContainer.copy(alpha = 0.72f)
                        ) {
                            Text(
                                text = if (allSelected) "取消全选" else "全选",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.onSecondaryButton,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }

                    Surface(
                        onClick = { if (selectedIndices.isNotEmpty()) onCopySelected() },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selectedIndices.isNotEmpty()) {
                            palette.primaryButtonContainer
                        } else {
                            palette.secondaryButtonContainer.copy(alpha = 0.4f)
                        },
                        modifier = Modifier.testTag("btn_copy_selected_lyrics")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.ContentCopy,
                                contentDescription = "复制所选歌词",
                                tint = if (selectedIndices.isNotEmpty()) palette.onPrimaryButton else palette.secondaryTextColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "复制歌词",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (selectedIndices.isNotEmpty()) palette.onPrimaryButton else palette.secondaryTextColor
                            )
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("DefaultLocale")
private fun formatTime(millis: Long): String {
    val totalSeconds = (millis / 1000).coerceAtLeast(0)
    return String.format("%02d:%02d", totalSeconds / 60, totalSeconds % 60)
}

private enum class QuickSubMenu {
    PLAYBACK_STATUS,
    LISTEN_TOGETHER,
    USB_EXCLUSIVE,
    ADD_TO_PLAYLIST
}

@Composable
private fun SaltQuickFunctionsView(
    displayedTrack: PlayableMedia?,
    audioFormatInfo: Akari.NCM.player.core.AudioFormatInfo,
    matchedQualityBadge: AudioQualityBadge? = null,
    playlistSourceType: PlaylistSourceType,
    isUsbExclusive: Boolean,
    usbDeviceName: String?,
    uacVersion: String? = null,
    usbDeviceDetails: Akari.NCM.player.core.UsbDeviceDetails? = null,
    loudnessState: Akari.NCM.player.core.loudness.LoudnessNormalizationState,
    eqState: Akari.NCM.player.core.eq.EqState = Akari.NCM.player.core.eq.EqState(),
    listenTogetherState: Akari.NCM.player.core.together.ListenTogetherUiState = Akari.NCM.player.core.together.ListenTogetherUiState(),
    listenTogetherCallbacks: Akari.NCM.player.core.together.ListenTogetherCallbacks = Akari.NCM.player.core.together.ListenTogetherCallbacks(),
    initialExpandListenTogether: Boolean = false,
    blurCoverBg: Boolean,
    isCanvasBgEnabled: Boolean = false,
    playlistManager: PlaylistManager,
    ncmApi: NcmApi,
    audioDownloadManager: AudioDownloadManager,
    palette: PlayerExpressivePalette,
    currentPullOffsetPx: () -> Float = { 0f },
    onPullDelta: (Float) -> Unit = {},
    onPullSettle: (Float) -> Unit = {},
    onDismiss: () -> Unit,
    onRequestDownload: (PlayableMedia.Online) -> Unit,
    onToggleUsbExclusive: (Boolean) -> Unit,
    onRequestUsbPermission: () -> Unit,
    onToggleLoudness: () -> Unit,
    onOpenParametricEq: () -> Unit = {},
    onToggleCanvasBg: () -> Unit = {},
    onToggleBlurCoverBg: () -> Unit,
    canOpenWikiOrComments: Boolean = false,
    onOpenSongWiki: () -> Unit = {},
    onOpenSongComments: () -> Unit = {}
) {
    val coverUrl = displayedTrack?.coverUrl
    val headerDraggableState = rememberDraggableState { deltaY ->
        onPullDelta(deltaY)
    }
    val nestedScrollConnection = rememberDrawerNestedScrollConnection(
        currentPullOffsetPx = currentPullOffsetPx,
        onPullDelta = onPullDelta,
        onPullSettle = onPullSettle
    )

    val contrastLevel by ThemePrefs.contrastLevelFlow.collectAsState()
    AmeGlasmioPlayerBackdrop(
        palette = palette,
        contrastLevel = contrastLevel,
        modifier = Modifier.fillMaxSize().background(palette.effectiveBackgroundColor),
        backgroundContent = {
            PlayerBackgroundLayer(
                coverUrl = coverUrl,
                blurCoverBg = blurCoverBg,
                palette = palette
            )
        },
        foregroundContent = {

        val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 20.dp)
        ) {
            // ── 顶部可下拉收起提示条（保持置顶，便于随时下拉返回播放界面）───────────
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .draggable(
                        orientation = Orientation.Vertical,
                        state = headerDraggableState,
                        onDragStopped = { velocity -> onPullSettle(velocity) }
                    )
            ) {
                Spacer(Modifier.height(8.dp))

                DrawerPullHandle(
                    hintText = "下滑此处返回播放界面",
                    contentDesc = "下滑或点击返回播放界面",
                    handleTestTag = "quick_functions_pull_handle",
                    palette = palette,
                    onDismiss = onDismiss
                )

                Spacer(Modifier.height(4.dp))
            }

            // ── 快捷功能可滚动区域（顶部歌曲卡片与「快捷功能与外观」标题随菜单一同滚动）────────
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .nestedScroll(nestedScrollConnection)
                    .padding(top = 4.dp)
                    .testTag("quick_functions_scroll_container")
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = palette.cardSurfaceColor.copy(alpha = 0.90f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("quick_functions_track_header")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.secondaryButtonContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            if (coverUrl != null) {
                                AsyncImage(
                                    model = coverUrl,
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                Icon(
                                    painter = androidx.compose.ui.res.painterResource(id = Akari.NCM.player.R.drawable.ic_ame_status),
                                    contentDescription = null,
                                    tint = palette.onSecondaryButton,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }

                        Spacer(Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = displayedTrack?.title ?: "未在播放",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.primaryTextColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = buildString {
                                    append(displayedTrack?.artist ?: "未知歌手")
                                    if (!displayedTrack?.album.isNullOrBlank()) append(" - ${displayedTrack?.album}")
                                },
                                fontSize = 12.sp,
                                color = palette.secondaryTextColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 2.dp)
                        .testTag("quick_functions_title_row"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "快捷功能与外观",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.primaryTextColor,
                        letterSpacing = 0.5.sp
                    )
                    Text(
                        text = "播放器",
                        fontSize = 12.sp,
                        color = palette.secondaryTextColor
                    )
                }

                QuickFunctionsCards(
                    displayedTrack = displayedTrack,
                    audioFormatInfo = audioFormatInfo,
                    matchedQualityBadge = matchedQualityBadge,
                    playlistSourceType = playlistSourceType,
                    isUsbExclusive = isUsbExclusive,
                    usbDeviceName = usbDeviceName,
                    uacVersion = uacVersion,
                    usbDeviceDetails = usbDeviceDetails,
                    loudnessState = loudnessState,
                    eqState = eqState,
                    listenTogetherState = listenTogetherState,
                    listenTogetherCallbacks = listenTogetherCallbacks,
                    initialExpandListenTogether = initialExpandListenTogether,
                    blurCoverBg = blurCoverBg,
                    isCanvasBgEnabled = isCanvasBgEnabled,
                    playlistManager = playlistManager,
                    ncmApi = ncmApi,
                    audioDownloadManager = audioDownloadManager,
                    palette = palette,
                    onRequestDownload = onRequestDownload,
                    onToggleUsbExclusive = onToggleUsbExclusive,
                    onRequestUsbPermission = onRequestUsbPermission,
                    onToggleLoudness = onToggleLoudness,
                    onOpenParametricEq = onOpenParametricEq,
                    onToggleCanvasBg = onToggleCanvasBg,
                    onToggleBlurCoverBg = onToggleBlurCoverBg,
                    canOpenWikiOrComments = canOpenWikiOrComments,
                    onOpenSongWiki = onOpenSongWiki,
                    onOpenSongComments = onOpenSongComments
                )
                Spacer(Modifier.height(navBarBottom + 24.dp))
            }
        }
        }
    )
}

@Composable
private fun QuickFunctionsCards(
    displayedTrack: PlayableMedia?,
    audioFormatInfo: Akari.NCM.player.core.AudioFormatInfo,
    matchedQualityBadge: AudioQualityBadge? = null,
    playlistSourceType: PlaylistSourceType,
    isUsbExclusive: Boolean,
    usbDeviceName: String?,
    uacVersion: String? = null,
    usbDeviceDetails: Akari.NCM.player.core.UsbDeviceDetails? = null,
    loudnessState: Akari.NCM.player.core.loudness.LoudnessNormalizationState,
    eqState: Akari.NCM.player.core.eq.EqState = Akari.NCM.player.core.eq.EqState(),
    listenTogetherState: Akari.NCM.player.core.together.ListenTogetherUiState = Akari.NCM.player.core.together.ListenTogetherUiState(),
    listenTogetherCallbacks: Akari.NCM.player.core.together.ListenTogetherCallbacks = Akari.NCM.player.core.together.ListenTogetherCallbacks(),
    initialExpandListenTogether: Boolean = false,
    blurCoverBg: Boolean,
    isCanvasBgEnabled: Boolean = false,
    playlistManager: PlaylistManager,
    ncmApi: NcmApi,
    audioDownloadManager: AudioDownloadManager,
    palette: PlayerExpressivePalette,
    onRequestDownload: (PlayableMedia.Online) -> Unit,
    onToggleUsbExclusive: (Boolean) -> Unit,
    onRequestUsbPermission: () -> Unit,
    onToggleLoudness: () -> Unit,
    onOpenParametricEq: () -> Unit = {},
    onToggleCanvasBg: () -> Unit = {},
    onToggleBlurCoverBg: () -> Unit,
    canOpenWikiOrComments: Boolean = false,
    onOpenSongWiki: () -> Unit = {},
    onOpenSongComments: () -> Unit = {}
) {
    val surfaceColor = palette.cardSurfaceColor.copy(alpha = 0.85f)
    val cardText = ensureContrast(palette.primaryTextColor, palette.cardSurfaceColor, 4.5f)
    val cardSubText = ensureContrast(palette.secondaryTextColor, palette.cardSurfaceColor, 3.8f)

    var expandedSubMenu by remember(initialExpandListenTogether) {
        mutableStateOf<QuickSubMenu?>(if (initialExpandListenTogether) QuickSubMenu.LISTEN_TOGETHER else null)
    }

    fun toggleSubMenu(target: QuickSubMenu) {
        expandedSubMenu = if (expandedSubMenu == target) null else target
    }

    // ── 0. Spotify 风格 Canvas 动态背景开关 ──
    Surface(
        onClick = onToggleCanvasBg,
        shape = RoundedCornerShape(20.dp),
        color = surfaceColor,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("quick_toggle_canvas_bg")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = palette.playedLyricColor,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Canvas 动态背景", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = cardText)
            }
            AmeSwitch(
                checked = isCanvasBgEnabled,
                onCheckedChange = { onToggleCanvasBg() },
                accentColorOverride = palette.primaryButtonContainer,
                backgroundForContrast = palette.cardSurfaceColor,
                colors = playerSwitchColors(palette),
                modifier = Modifier.testTag("switch_player_canvas_bg")
            )
        }
    }

    // ── 1. 播放页模糊封面背景切换开关 ──
    Surface(
        onClick = onToggleBlurCoverBg,
        shape = RoundedCornerShape(20.dp),
        color = surfaceColor,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("quick_toggle_blur_cover_bg")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (blurCoverBg) Icons.Rounded.BlurOn else Icons.Rounded.BlurOff,
                contentDescription = null,
                tint = palette.playedLyricColor,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("模糊歌曲封面背景", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = cardText)
            }
            AmeSwitch(
                checked = blurCoverBg,
                onCheckedChange = { onToggleBlurCoverBg() },
                accentColorOverride = palette.primaryButtonContainer,
                backgroundForContrast = palette.cardSurfaceColor,
                colors = playerSwitchColors(palette),
                modifier = Modifier.testTag("switch_player_blur_cover_bg")
            )
        }
    }

    // ── 2. 播放状态（二级菜单内联展开）──
    val isStatusExpanded = expandedSubMenu == QuickSubMenu.PLAYBACK_STATUS
    val statusChevronRotation by animateFloatAsState(
        targetValue = if (isStatusExpanded) 180f else 0f,
        animationSpec = tween(220),
        label = "StatusChevronRotation"
    )
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = surfaceColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable { toggleSubMenu(QuickSubMenu.PLAYBACK_STATUS) }
                    .padding(14.dp)
                    .testTag("quick_card_playback_status"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Equalizer, contentDescription = null, tint = palette.playedLyricColor, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("播放状态", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = cardText)
                }
                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = if (isStatusExpanded) "收起播放状态" else "展开播放状态",
                    tint = cardSubText,
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer { rotationZ = statusChevronRotation }
                )
            }

            AnimatedVisibility(
                visible = isStatusExpanded,
                enter = expandVertically(tween(240)) + fadeIn(tween(200)),
                exit = shrinkVertically(tween(200)) + fadeOut(tween(160))
            ) {
                PlaybackStatusSubMenuContent(
                    media = displayedTrack,
                    audioFormatInfo = audioFormatInfo,
                    matchedQualityBadge = matchedQualityBadge,
                    isUsbExclusive = isUsbExclusive,
                    usbDeviceName = usbDeviceName,
                    uacVersion = uacVersion,
                    hasUsbPermission = usbDeviceDetails?.hasPermission == true,
                    loudnessState = loudnessState,
                    cardText = cardText,
                    cardSubText = cardSubText
                )
            }
        }
    }

    // ── 2.5 一起听（官方双人 1v1 / 多人派对，默认极简无冗余描述，内联平滑展开）──
    Akari.NCM.player.ui.component.ListenTogetherQuickCard(
        state = listenTogetherState,
        callbacks = listenTogetherCallbacks,
        expanded = expandedSubMenu == QuickSubMenu.LISTEN_TOGETHER,
        onToggleExpand = { toggleSubMenu(QuickSubMenu.LISTEN_TOGETHER) },
        palette = palette,
        surfaceColor = surfaceColor,
        cardText = cardText,
        cardSubText = cardSubText
    )

    // ── 3. 独占 USB 通道（二级菜单内联展开 + 重写说明）──
    val hasDevice = !usbDeviceName.isNullOrBlank()
    val isUac3Unsupported = hasDevice && uacVersion == "UAC 3.0"
    val hasUsbPermission = usbDeviceDetails?.hasPermission == true
    val isUsbExclusiveActive = isUsbExclusive && hasDevice && hasUsbPermission && !isUac3Unsupported
    val isUsbPendingPermission = isUsbExclusive && hasDevice && !hasUsbPermission
    val isUsbExpanded = expandedSubMenu == QuickSubMenu.USB_EXCLUSIVE
    val usbChevronRotation by animateFloatAsState(
        targetValue = if (isUsbExpanded) 180f else 0f,
        animationSpec = tween(220),
        label = "UsbChevronRotation"
    )

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = surfaceColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable { toggleSubMenu(QuickSubMenu.USB_EXCLUSIVE) }
                    .padding(14.dp)
                    .testTag("quick_card_usb_exclusive"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Usb, contentDescription = null, tint = palette.playedLyricColor, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("独占 USB 通道", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = cardText)
                        when {
                            isUac3Unsupported -> {
                                Spacer(Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = palette.secondaryButtonContainer
                                ) {
                                    Text(
                                        "暂不支持",
                                        fontSize = 10.sp,
                                        color = palette.onSecondaryButton,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            isUsbExclusiveActive -> {
                                Spacer(Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = palette.primaryButtonContainer
                                ) {
                                    Text(
                                        "ON",
                                        fontSize = 10.sp,
                                        color = palette.onPrimaryButton,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            isUsbPendingPermission -> {
                                Spacer(Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = palette.secondaryButtonContainer,
                                    modifier = Modifier.testTag("badge_usb_pending_permission")
                                ) {
                                    Text(
                                        "待授权",
                                        fontSize = 10.sp,
                                        color = palette.onSecondaryButton,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            isUsbExclusive -> {
                                Spacer(Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = palette.secondaryButtonContainer
                                ) {
                                    Text(
                                        "待接入",
                                        fontSize = 10.sp,
                                        color = palette.onSecondaryButton,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                    }
                    val uacTag = if (!uacVersion.isNullOrBlank() && uacVersion != "未连接") " ($uacVersion)" else ""
                    val subText = when {
                        isUac3Unsupported -> "UAC 3.0 暂不支持独占"
                        isUsbExclusiveActive -> "已独占绑定: $usbDeviceName$uacTag"
                        isUsbPendingPermission -> "待授权: 请确认 USB 权限以启用独占 ($usbDeviceName$uacTag)"
                        hasDevice -> "$usbDeviceName$uacTag"
                        else -> null
                    }
                    if (subText != null) {
                        Text(subText, fontSize = 12.sp, color = cardSubText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = if (isUsbExpanded) "收起独占 USB 通道" else "展开独占 USB 通道",
                    tint = cardSubText,
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer { rotationZ = usbChevronRotation }
                )
            }

            AnimatedVisibility(
                visible = isUsbExpanded,
                enter = expandVertically(tween(240)) + fadeIn(tween(200)),
                exit = shrinkVertically(tween(200)) + fadeOut(tween(160))
            ) {
                UsbExclusiveSubMenuContent(
                    isExclusive = isUsbExclusive,
                    usbDeviceName = usbDeviceName,
                    uacVersion = uacVersion,
                    deviceDetails = usbDeviceDetails,
                    palette = palette,
                    cardText = cardText,
                    cardSubText = cardSubText,
                    onToggleExclusive = onToggleUsbExclusive,
                    onRequestPermission = onRequestUsbPermission
                )
            }
        }
    }

    // ── 4. 音量均衡快捷开关 ──
    Surface(
        onClick = onToggleLoudness,
        shape = RoundedCornerShape(20.dp),
        color = surfaceColor,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("quick_card_loudness")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = palette.playedLyricColor, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("音量均衡 (EBU R128)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = cardText)
                    if (loudnessState.isEnabled && loudnessState.isBypassedForUsbExclusive) {
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = palette.secondaryButtonContainer
                        ) {
                            Text(
                                "已旁路",
                                fontSize = 10.sp,
                                color = palette.onSecondaryButton,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    } else if (loudnessState.isEnabled) {
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = palette.primaryButtonContainer
                        ) {
                            Text(
                                "ON",
                                fontSize = 10.sp,
                                color = palette.onPrimaryButton,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                val offsetDetail = loudnessState.gainOffsetSummary
                if (loudnessState.isEnabled && loudnessState.isBypassedForUsbExclusive && offsetDetail != null) {
                    Text(
                        text = "USB 独占源码旁路 (Bit-Perfect)",
                        fontSize = 12.sp,
                        color = cardSubText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = offsetDetail,
                        fontSize = 12.sp,
                        color = cardSubText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("quick_card_loudness_offset")
                    )
                } else {
                    Text(
                        text = loudnessState.statusSummary,
                        fontSize = 12.sp,
                        color = cardSubText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("quick_card_loudness_offset")
                    )
                }
            }
        }
    }

    // ── 4.5 参数均衡器 (PEQ) ──
    Surface(
        onClick = onOpenParametricEq,
        shape = RoundedCornerShape(20.dp),
        color = surfaceColor,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("quick_card_parametric_eq")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Tune, contentDescription = null, tint = palette.playedLyricColor, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("参数均衡器 (PEQ)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = cardText)
                    if (eqState.isEnabled) {
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = palette.primaryButtonContainer
                        ) {
                            Text(
                                "ON",
                                fontSize = 10.sp,
                                color = palette.onPrimaryButton,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                val eqStatusSummary = when {
                    !eqState.isEnabled -> "已关闭"
                    eqState.mode == Akari.NCM.player.core.eq.EqMode.HEADPHONE_MATCH -> {
                        val a = eqState.selectedHeadphoneA?.displayName
                        val b = eqState.selectedHeadphoneB?.displayName
                        if (a != null && b != null) "$a → $b" else "A → B"
                    }
                    eqState.mode == Akari.NCM.player.core.eq.EqMode.HEADPHONE_CORRECTION -> {
                        eqState.selectedHeadphoneA?.displayName ?: "耳机校正"
                    }
                    eqState.manualEqStyle == Akari.NCM.player.core.eq.ManualEqStyle.GRAPHIC -> {
                        val matched = Akari.NCM.player.core.eq.GraphicEqPresets.matchPreset(eqState.graphicEqGainsDb)
                        if (matched != null) "10段均衡 · ${matched.name}" else "10段图示均衡"
                    }
                    else -> "手动 PEQ"
                }
                Text(
                    text = eqStatusSummary,
                    fontSize = 12.sp,
                    color = cardSubText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    // ── 5. 添加到歌单（二级菜单内联展开）──
    val isPlaylistExpanded = expandedSubMenu == QuickSubMenu.ADD_TO_PLAYLIST
    val playlistChevronRotation by animateFloatAsState(
        targetValue = if (isPlaylistExpanded) 180f else 0f,
        animationSpec = tween(220),
        label = "PlaylistChevronRotation"
    )
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = surfaceColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable { toggleSubMenu(QuickSubMenu.ADD_TO_PLAYLIST) }
                    .padding(14.dp)
                    .testTag("quick_card_add_to_playlist"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.PlaylistAdd, contentDescription = null, tint = palette.playedLyricColor, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("添加到歌单", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = cardText)
                }
                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = if (isPlaylistExpanded) "收起添加到歌单" else "展开添加到歌单",
                    tint = cardSubText,
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer { rotationZ = playlistChevronRotation }
                )
            }

            AnimatedVisibility(
                visible = isPlaylistExpanded,
                enter = expandVertically(tween(240)) + fadeIn(tween(200)),
                exit = shrinkVertically(tween(200)) + fadeOut(tween(160))
            ) {
                AddToPlaylistSubMenuContent(
                    song = displayedTrack,
                    playlistManager = playlistManager,
                    ncmApi = ncmApi,
                    audioDownloadManager = audioDownloadManager,
                    palette = palette,
                    cardText = cardText,
                    cardSubText = cardSubText
                )
            }
        }
    }

    // ── 6. 下载音频（下载前弹出目标音质选择框）──
    val downloadableTrack = remember(displayedTrack, playlistSourceType) {
        when (val track = displayedTrack) {
            is PlayableMedia.Online -> track
            is PlayableMedia.LocalNcm -> {
                if (playlistSourceType != PlaylistSourceType.LOCAL && track.id.toLongOrNull() != null) {
                    PlayableMedia.Online(
                        id = track.id,
                        title = track.title,
                        artist = track.artist,
                        album = track.album,
                        coverUrl = track.coverUrl,
                        durationMs = track.durationMs
                    )
                } else null
            }
            null -> null
        }
    }
    if (downloadableTrack != null) {
        val activeTasks by audioDownloadManager.activeTasks.collectAsState()
        val downloadedTracks by audioDownloadManager.downloadedTracks.collectAsState()
        val taskState = activeTasks[downloadableTrack.id]
        val isDownloading = taskState?.status == DownloadStatus.QUEUED || taskState?.status == DownloadStatus.DOWNLOADING
        val isDownloaded = remember(downloadableTrack.id, downloadedTracks) {
            downloadedTracks.any { it.songId == downloadableTrack.id }
        }
        Surface(
            onClick = { if (!isDownloading) onRequestDownload(downloadableTrack) },
            shape = RoundedCornerShape(20.dp),
            color = surfaceColor,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("quick_card_download_audio")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (isDownloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                    contentDescription = null,
                    tint = palette.playedLyricColor,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (isDownloaded) "重新下载音频" else "下载音频",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = cardText
                        )
                        if (isDownloaded && !isDownloading) {
                            Spacer(Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = palette.primaryButtonContainer
                            ) {
                                Text(
                                    text = "已下载",
                                    fontSize = 10.sp,
                                    color = palette.onPrimaryButton,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    val subtitleText = when {
                        isDownloading && taskState != null && taskState.totalBytes > 0L -> {
                            val pct = (taskState.progress * 100f).roundToInt()
                            "${taskState.targetQuality.label} · $pct%"
                        }
                        isDownloading -> "正在下载..."
                        else -> null
                    }
                    if (subtitleText != null) {
                        Text(
                            text = subtitleText,
                            fontSize = 12.sp,
                            color = cardSubText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    if (canOpenWikiOrComments) {
        Surface(
            onClick = onOpenSongWiki,
            shape = RoundedCornerShape(20.dp),
            color = surfaceColor,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("quick_card_song_wiki")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Rounded.AutoStories,
                    contentDescription = null,
                    tint = palette.playedLyricColor,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "歌曲百科",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = cardText,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Surface(
            onClick = onOpenSongComments,
            shape = RoundedCornerShape(20.dp),
            color = surfaceColor,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("quick_card_song_comments")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Rounded.ChatBubbleOutline,
                    contentDescription = null,
                    tint = palette.playedLyricColor,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "查看评论",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = cardText,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun UsbExclusiveSubMenuContent(
    isExclusive: Boolean,
    usbDeviceName: String?,
    uacVersion: String?,
    deviceDetails: Akari.NCM.player.core.UsbDeviceDetails?,
    palette: PlayerExpressivePalette,
    cardText: Color,
    cardSubText: Color,
    onToggleExclusive: (Boolean) -> Unit,
    onRequestPermission: () -> Unit
) {
    val hasDevice = !usbDeviceName.isNullOrBlank()
    val hasPermission = deviceDetails?.hasPermission == true
    val isExclusiveActive = isExclusive && hasDevice && hasPermission
    val isPendingPermission = isExclusive && hasDevice && !hasPermission
    val isUac2 = uacVersion?.contains("2.0") == true
    val isUac3 = uacVersion?.contains("3.0") == true

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
            .testTag("quick_submenu_usb_exclusive")
    ) {
        HorizontalDivider(color = cardSubText.copy(alpha = 0.2f))

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = palette.secondaryButtonContainer.copy(alpha = 0.45f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("启用 USB 硬件独占", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = cardText)
                    if (isPendingPermission) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "待授权 · 尚未获得 USB 访问权限，独占尚未生效",
                            fontSize = 12.sp,
                            color = cardSubText
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                AmeSwitch(
                    checked = isExclusive,
                    onCheckedChange = { onToggleExclusive(it) },
                    enabled = hasDevice || isExclusive,
                    accentColorOverride = palette.primaryButtonContainer,
                    backgroundForContrast = palette.cardSurfaceColor,
                    colors = playerSwitchColors(palette),
                    modifier = Modifier.testTag("switch_usb_exclusive")
                )
            }
        }

        if (isPendingPermission) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.secondaryButtonContainer.copy(alpha = 0.65f),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("usb_pending_permission_banner")
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "待授权：系统尚未授予此 USB 声卡硬件访问权限，当前仍使用系统音频路由。",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = cardText
                    )
                    FilledTonalButton(
                        onClick = onRequestPermission,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("btn_request_usb_permission")
                    ) {
                        Icon(Icons.Rounded.Usb, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("申请 USB 硬件权限", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // ── USB 独立音量衰减（对 USB 独占与标准模式均生效）──
        val usbPreAttenuationEnabled by ThemePrefs.usbPreAttenuationEnabledFlow.collectAsState()
        val usbAttenuationMatchMode by ThemePrefs.usbAttenuationMatchModeFlow.collectAsState()
        val usbDefaultAttenuationDb by ThemePrefs.usbDefaultAttenuationDbFlow.collectAsState()
        val usbDeviceAttenuationMap by ThemePrefs.usbDeviceAttenuationMapFlow.collectAsState()
        val currentUsbName = deviceDetails?.productName?.takeIf { it.isNotBlank() }
            ?: usbDeviceName?.takeIf { it.isNotBlank() }
        val activeDeviceKey = ThemePrefs.activeUsbDeviceKey(deviceDetails, currentUsbName)
        val activeDb = when (usbAttenuationMatchMode) {
            UsbAttenuationMatchMode.GLOBAL -> usbDefaultAttenuationDb
            else -> activeDeviceKey?.let { usbDeviceAttenuationMap[it] } ?: usbDefaultAttenuationDb
        }
        val sliderTargetLabel = if (usbAttenuationMatchMode != UsbAttenuationMatchMode.GLOBAL && activeDeviceKey != null) {
            val uidSuffix = deviceDetails
                ?.takeIf { it.vendorId != 0 || it.productId != 0 }
                ?.let { " (${it.formattedVidPid})" }
                .orEmpty()
            "${currentUsbName ?: activeDeviceKey}$uidSuffix"
        } else {
            null
        }

        var isAttenuationExpanded by remember { mutableStateOf(false) }
        val attenuationChevronRotation by animateFloatAsState(
            targetValue = if (isAttenuationExpanded) 180f else 0f,
            animationSpec = tween(220),
            label = "UsbAttenuationChevronRotation"
        )

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = palette.secondaryButtonContainer.copy(alpha = 0.45f),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("quick_usb_pre_attenuation")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { isAttenuationExpanded = !isAttenuationExpanded }
                        .padding(12.dp)
                        .testTag("quick_usb_pre_attenuation_header"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "USB 独立音量衰减",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = cardText
                            )
                            if (usbPreAttenuationEnabled) {
                                Spacer(Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = palette.primaryButtonContainer
                                ) {
                                    Text(
                                        text = "ON",
                                        fontSize = 10.sp,
                                        color = palette.onPrimaryButton,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = if (usbPreAttenuationEnabled) {
                                String.format("%.1f dB · %s", activeDb, usbAttenuationMatchMode.label)
                            } else {
                                "未启用"
                            },
                            fontSize = 12.sp,
                            color = cardSubText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = if (isAttenuationExpanded) "收起 USB 独立音量衰减" else "展开 USB 独立音量衰减",
                        tint = cardSubText,
                        modifier = Modifier
                            .size(20.dp)
                            .graphicsLayer { rotationZ = attenuationChevronRotation }
                    )
                }

                AnimatedVisibility(
                    visible = isAttenuationExpanded,
                    enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                    exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                            .testTag("quick_usb_pre_attenuation_content"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HorizontalDivider(color = cardSubText.copy(alpha = 0.18f))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { ThemePrefs.usbPreAttenuationEnabled = !usbPreAttenuationEnabled },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "启用独立音量衰减",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = cardText,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            AmeSwitch(
                                checked = usbPreAttenuationEnabled,
                                onCheckedChange = { ThemePrefs.usbPreAttenuationEnabled = it },
                                accentColorOverride = palette.primaryButtonContainer,
                                backgroundForContrast = palette.cardSurfaceColor,
                                colors = playerSwitchColors(palette),
                                modifier = Modifier.testTag("switch_usb_pre_attenuation")
                            )
                        }

                        AnimatedVisibility(
                            visible = usbPreAttenuationEnabled,
                            enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                            exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                HorizontalDivider(color = cardSubText.copy(alpha = 0.18f))

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    UsbAttenuationMatchMode.entries.forEach { mode ->
                                        FilterChip(
                                            selected = usbAttenuationMatchMode == mode,
                                            onClick = { ThemePrefs.usbAttenuationMatchMode = mode },
                                            label = {
                                                Text(
                                                    text = mode.label,
                                                    fontSize = 12.sp
                                                )
                                            },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = palette.primaryButtonContainer,
                                                selectedLabelColor = palette.onPrimaryButton,
                                                labelColor = cardText
                                            )
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (sliderTargetLabel != null) {
                                        Text(
                                            text = sliderTargetLabel,
                                            fontSize = 12.sp,
                                            color = cardSubText,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(Modifier.width(8.dp))
                                    } else {
                                        Spacer(Modifier.weight(1f))
                                    }
                                    Text(
                                        text = String.format("%.1f dB", activeDb),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.playedLyricColor,
                                        modifier = Modifier.testTag("text_usb_attenuation_db")
                                    )
                                }

                                AmeSlider(
                                    value = activeDb,
                                    onValueChange = { raw ->
                                        val snapped = (kotlin.math.round(raw * 2f) / 2f)
                                            .coerceIn(ThemePrefs.USB_ATTENUATION_DB_MIN, ThemePrefs.USB_ATTENUATION_DB_MAX)
                                        if (usbAttenuationMatchMode != UsbAttenuationMatchMode.GLOBAL && activeDeviceKey != null) {
                                            ThemePrefs.setUsbDeviceAttenuationDb(activeDeviceKey, snapped)
                                        } else {
                                            ThemePrefs.usbDefaultAttenuationDb = snapped
                                        }
                                    },
                                    valueRange = ThemePrefs.USB_ATTENUATION_DB_MIN..ThemePrefs.USB_ATTENUATION_DB_MAX,
                                    steps = 47,
                                    activeTrackColor = palette.primaryButtonContainer,
                                    inactiveTrackColor = cardSubText.copy(alpha = 0.25f),
                                    colors = SliderDefaults.colors(
                                        thumbColor = palette.primaryButtonContainer,
                                        activeTrackColor = palette.primaryButtonContainer,
                                        inactiveTrackColor = cardSubText.copy(alpha = 0.25f)
                                    ),
                                    modifier = Modifier.testTag("slider_usb_pre_attenuation")
                                )

                                if (usbAttenuationMatchMode != UsbAttenuationMatchMode.GLOBAL && usbDeviceAttenuationMap.isNotEmpty()) {
                                    Text(
                                        text = "已保存的 USB 设备衰减配置",
                                        fontSize = 11.sp,
                                        color = cardSubText
                                    )
                                    usbDeviceAttenuationMap.entries.forEach { (key, db) ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = key,
                                                fontSize = 12.sp,
                                                color = cardText,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = String.format("%.1f dB", db),
                                                fontSize = 12.sp,
                                                color = palette.playedLyricColor
                                            )
                                            TextButton(
                                                onClick = { ThemePrefs.removeUsbDeviceAttenuation(key) },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                            ) {
                                                Text("移除", fontSize = 11.sp, color = cardSubText)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = palette.secondaryButtonContainer.copy(alpha = 0.30f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (hasDevice) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = palette.playedLyricColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            if (hasDevice) "已识别 USB 音频硬件" else "尚未接入 USB 声卡",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = cardText
                        )
                        Text(
                            if (hasDevice) {
                                val mfg = deviceDetails?.manufacturerName?.takeIf { it.isNotBlank() }
                                if (mfg != null) "$mfg · $usbDeviceName" else (usbDeviceName ?: "未知 USB 音频设备")
                            } else "请插紧 USB 耳放/小尾巴或检查 Type-C 连接",
                            fontSize = 12.sp,
                            color = cardSubText
                        )
                    }
                }

                if (hasDevice) {
                    HorizontalDivider(color = cardSubText.copy(alpha = 0.2f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = palette.primaryButtonContainer
                        ) {
                            Text(
                                text = uacVersion ?: "UAC 1.0 / 2.0",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.onPrimaryButton,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = when {
                                isUac2 -> "高速异步等时传输 (支持 192kHz+ 及 Hi-Res)"
                                isUac3 -> "新一代低功耗音频协议"
                                else -> "标准音频模式 (最高 96kHz / 24-bit)"
                            },
                            fontSize = 11.sp,
                            color = cardSubText
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (deviceDetails != null && (deviceDetails.vendorId > 0 || deviceDetails.productId > 0)) {
                            Text(
                                "硬件标识: ${deviceDetails.formattedVidPid}",
                                fontSize = 11.sp,
                                color = cardSubText
                            )
                        }
                        val statusText = when {
                            isExclusiveActive -> "独占状态: 🟢 硬件独占直通生效中 (Bit-Perfect · 音量均衡已旁路)"
                            isPendingPermission -> "独占状态: 🟠 待授权 · 等待授予 USB 硬件访问权限（尚未启用独占）"
                            isExclusive -> "独占状态: 🟡 等待 USB DAC 硬件接入"
                            else -> "独占状态: ⚪ 系统共享音频路由"
                        }
                        Text(
                            statusText,
                            fontSize = 11.sp,
                            color = if (isExclusiveActive) palette.playedLyricColor else cardSubText
                        )
                    }
                }
            }
        }
    }
}

@SuppressLint("DefaultLocale")
@Composable
private fun PlaybackStatusSubMenuContent(
    media: PlayableMedia?,
    audioFormatInfo: Akari.NCM.player.core.AudioFormatInfo,
    matchedQualityBadge: AudioQualityBadge? = null,
    isUsbExclusive: Boolean = false,
    usbDeviceName: String? = null,
    uacVersion: String? = null,
    hasUsbPermission: Boolean = false,
    loudnessState: Akari.NCM.player.core.loudness.LoudnessNormalizationState,
    cardText: Color,
    cardSubText: Color
) {
    val context = LocalContext.current

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
            .testTag("quick_submenu_playback_status")
    ) {
        HorizontalDivider(color = cardSubText.copy(alpha = 0.2f))

        if (media == null) {
            Text("当前未加载任何曲目", fontSize = 13.sp, color = cardSubText)
            return
        }

        val isLocal = media.isLocal
        val displayQualityText = remember(matchedQualityBadge, audioFormatInfo) {
            AudioQualityClassifier.formatDisplayLabel(matchedQualityBadge, audioFormatInfo)
        }
        val sourceText = if (isLocal) {
            if (displayQualityText != null) "本地存储 (Local) · $displayQualityText"
            else "本地存储 (Local)"
        } else {
            "云端在线 (Cloud) · ${Akari.NCM.player.core.QualityLevel.displayLabelFor(audioFormatInfo.qualityLevel)}"
        }
        val actualQualityText = if (audioFormatInfo.qualityLevel != null) {
            "${Akari.NCM.player.core.QualityLevel.displayLabelFor(audioFormatInfo.qualityLevel)} (${audioFormatInfo.qualityLevel})"
        } else {
            "正在解析..."
        }

        val fileSizeText = remember(media, audioFormatInfo.fileSizeBytes) {
            val bytes = if (media is PlayableMedia.LocalNcm) {
                runCatching {
                    val uri = android.net.Uri.parse(media.uri)
                    if (uri.scheme == "content") {
                        context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
                    } else {
                        java.io.File(uri.path ?: "").length()
                    }
                }.getOrDefault(0L)
            } else {
                audioFormatInfo.fileSizeBytes
            }
            if (bytes > 0) {
                val mb = bytes / (1024f * 1024f)
                if (mb >= 1.0f) String.format("%.2f MB (%d 字节)", mb, bytes)
                else String.format("%.1f KB (%d 字节)", bytes / 1024f, bytes)
            } else if (media is PlayableMedia.LocalNcm) "未知" else null
        }

        val sampleRateText = if (audioFormatInfo.sampleRateHz > 0) {
            String.format("%.1f kHz", audioFormatInfo.sampleRateHz / 1000f)
        } else "44.1 kHz"

        val bitrateText = if (audioFormatInfo.bitrateKbps > 0) {
            "${audioFormatInfo.bitrateKbps} kbps"
        } else "标准 / 动态比特率"

        val context = LocalContext.current
        val haptic = LocalHapticFeedback.current
        val bitDepthText = "${audioFormatInfo.bitDepthBits}-bit"

        InfoRow(
            label = "歌曲名称",
            value = media.title,
            labelColor = cardSubText,
            valueColor = cardText,
            onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                copyOriginalTextToClipboard(context, "曲名", media.title, "已复制曲名")
            }
        )
        InfoRow(
            label = "艺术家",
            value = media.artist,
            labelColor = cardSubText,
            valueColor = cardText,
            onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                copyOriginalTextToClipboard(context, "歌手", media.artist, "已复制歌手")
            }
        )
        InfoRow(
            label = "专辑名称",
            value = media.album,
            labelColor = cardSubText,
            valueColor = cardText,
            onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                copyOriginalTextToClipboard(context, "专辑", media.album, "已复制专辑")
            }
        )
        HorizontalDivider(color = cardSubText.copy(alpha = 0.16f))
        InfoRow("音频来源", sourceText, cardSubText, cardText)
        if (!isLocal) {
            InfoRow("实际音质层级", actualQualityText, cardSubText, cardText)
        }
        if (fileSizeText != null) {
            val sizeLabel = if (isLocal) "本地文件大小" else "音频文件大小"
            InfoRow(sizeLabel, fileSizeText, cardSubText, cardText)
        }
        if (isUsbExclusive && !usbDeviceName.isNullOrBlank()) {
            val uacTag = if (!uacVersion.isNullOrBlank() && uacVersion != "未连接") " ($uacVersion)" else ""
            val routeValue = if (hasUsbPermission) {
                "USB 硬件独占直通 · $usbDeviceName$uacTag"
            } else {
                "系统共享音频路由 · $usbDeviceName$uacTag (USB 独占待授权)"
            }
            InfoRow("输出通道", routeValue, cardSubText, cardText)
        }
        HorizontalDivider(color = cardSubText.copy(alpha = 0.16f))
        InfoRow("实时比特率", bitrateText, cardSubText, cardText)
        InfoRow("采样率 / 位深", "$sampleRateText  ·  $bitDepthText", cardSubText, cardText)
        if (!audioFormatInfo.mimeType.isNullOrBlank()) {
            InfoRow("音频编码格式", audioFormatInfo.mimeType, cardSubText, cardText)
        }
        if (!loudnessState.isBypassedForUsbExclusive && loudnessState.sourceLoudnessLufs != null) {
            HorizontalDivider(color = cardSubText.copy(alpha = 0.16f))
            val peakText = if (loudnessState.sourcePeakDb != null) String.format(" · 真峰值: %.1f dBTP", loudnessState.sourcePeakDb) else ""
            InfoRow(
                "曲目综合响度",
                String.format("%.1f LUFS%s", loudnessState.sourceLoudnessLufs, peakText),
                cardSubText,
                cardText
            )
        }
    }
}

@Composable
private fun AddToPlaylistSubMenuContent(
    song: PlayableMedia?,
    playlistManager: PlaylistManager,
    ncmApi: NcmApi,
    audioDownloadManager: AudioDownloadManager,
    palette: PlayerExpressivePalette,
    cardText: Color,
    cardSubText: Color
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playlists by playlistManager.playlists.collectAsState()
    var showInlineCreate by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var lastAddedPlaylistName by remember { mutableStateOf<String?>(null) }

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
            .testTag("quick_submenu_add_to_playlist")
    ) {
        HorizontalDivider(color = cardSubText.copy(alpha = 0.2f))

        if (song == null) {
            Text("当前未播放任何曲目", fontSize = 13.sp, color = cardSubText)
            return
        }

        if (lastAddedPlaylistName != null) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = palette.primaryButtonContainer.copy(alpha = 0.22f),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("quick_playlist_added_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = palette.playedLyricColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "已添加至「$lastAddedPlaylistName」",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cardText
                    )
                }
            }
        }

        Surface(
            onClick = { showInlineCreate = !showInlineCreate },
            shape = RoundedCornerShape(12.dp),
            color = palette.primaryButtonContainer,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("quick_playlist_create_toggle")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    if (showInlineCreate) Icons.Rounded.Close else Icons.Rounded.Add,
                    contentDescription = "新建歌单",
                    tint = palette.onPrimaryButton,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (showInlineCreate) "收起新建歌单" else "新建歌单并添加",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.onPrimaryButton
                )
            }
        }

        AnimatedVisibility(
            visible = showInlineCreate,
            enter = expandVertically(tween(200)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    placeholder = { Text("输入新歌单名称", fontSize = 13.sp, color = cardSubText) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("quick_playlist_name_input")
                )
                FilledTonalButton(
                    onClick = {
                        val trimmed = newPlaylistName.trim()
                        if (trimmed.isNotEmpty()) {
                            val created = playlistManager.createPlaylist(trimmed)
                            playlistManager.addSongToPlaylist(created.id, song)
                            lastAddedPlaylistName = created.name
                            newPlaylistName = ""
                            showInlineCreate = false
                            Toast.makeText(context, "已创建并添加到「${created.name}」", Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = newPlaylistName.isNotBlank(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("quick_playlist_create_confirm")
                ) {
                    Text("添加", fontWeight = FontWeight.Bold)
                }
            }
        }

        var rejectedQuickCloudTarget by remember { mutableStateOf<String?>(null) }
        val editablePlaylists = remember(playlists) {
            playlists.filter {
                !it.isSystemLocalPlaylist &&
                    !it.isCloudAlbum &&
                    it.resolvedCategory != Akari.NCM.player.data.PlaylistCategory.SUBSCRIBED_PLAYLIST
            }
        }
        if (editablePlaylists.isEmpty()) {
            Text(
                "暂无自建歌单，点击上方新建歌单即可添加",
                fontSize = 12.sp,
                color = cardSubText,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                editablePlaylists.forEach { playlist ->
                    Surface(
                        onClick = {
                            if (playlist.isCloudPlaylist) {
                                val cloudSongId = playlistManager.resolveCloudSongId(song)
                                if (cloudSongId == null) {
                                    rejectedQuickCloudTarget = playlist.name
                                    return@Surface
                                }
                                playlistManager.addSongToPlaylist(playlist.id, song)
                                val cloudPid = playlist.ncmPlaylistId
                                if (cloudPid != null && cloudPid > 0L) {
                                    scope.launch(Dispatchers.IO) {
                                        ncmApi.updatePlaylistTracks("add", cloudPid, cloudSongId.toString())
                                    }
                                }
                            } else {
                                playlistManager.addSongToPlaylist(playlist.id, song)
                            }
                            playlistManager.playlists.value.find { it.id == playlist.id }?.let { updatedPlaylist ->
                                if (audioDownloadManager.isAutoDownloadEnabledForPlaylist(updatedPlaylist)) {
                                    audioDownloadManager.autoDownloadPlaylist(updatedPlaylist, forceManual = false)
                                }
                            }
                            lastAddedPlaylistName = playlist.name
                            Toast.makeText(context, "已添加到「${playlist.name}」", Toast.LENGTH_SHORT).show()
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = palette.secondaryButtonContainer.copy(alpha = 0.35f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("quick_playlist_item_${playlist.id}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.QueueMusic,
                                contentDescription = null,
                                tint = palette.playedLyricColor,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    playlist.name,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cardText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "${playlist.songs.size} 首歌曲",
                                    fontSize = 11.sp,
                                    color = cardSubText
                                )
                            }
                            Icon(
                                Icons.Rounded.AddCircleOutline,
                                contentDescription = "添加到 ${playlist.name}",
                                tint = cardSubText,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        if (rejectedQuickCloudTarget != null) {
            AlertDialog(
                onDismissRequest = { rejectedQuickCloudTarget = null },
                title = { Text("无法移入云端歌单", fontWeight = FontWeight.ExtraBold) },
                text = {
                    Text("「${song.title}」为本地未匹配云端 ID 的歌曲，不可移入云端歌单「$rejectedQuickCloudTarget」，已拒绝本次移入。")
                },
                confirmButton = {
                    TextButton(onClick = { rejectedQuickCloudTarget = null }) {
                        Text("知道了")
                    }
                }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InfoRow(
    label: String,
    value: String,
    labelColor: Color,
    valueColor: Color,
    onLongClick: (() -> Unit)? = null
) {
    val rowModifier = if (onLongClick != null) {
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(
                onClick = {},
                onLongClick = onLongClick
            )
    } else {
        Modifier.fillMaxWidth()
    }
    Column(modifier = rowModifier) {
        Text(label, fontSize = 12.sp, color = labelColor)
        Spacer(Modifier.height(2.dp))
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = valueColor)
    }
}

internal enum class LyricTranslateButtonMode {
    HIDDEN,
    DIRECT_TRANSLATION,
    DIRECT_ROMAJI,
    MENU_BOTH
}

internal fun resolveLyricTranslateButtonMode(
    hasTranslation: Boolean,
    hasRomaji: Boolean
): LyricTranslateButtonMode = when {
    hasTranslation && hasRomaji -> LyricTranslateButtonMode.MENU_BOTH
    hasTranslation -> LyricTranslateButtonMode.DIRECT_TRANSLATION
    hasRomaji -> LyricTranslateButtonMode.DIRECT_ROMAJI
    else -> LyricTranslateButtonMode.HIDDEN
}

internal fun formatLyricsForCopy(
    lines: List<LyricLine>,
    selectedIndices: Set<Int>,
    includeTranslation: Boolean,
    includeRomaji: Boolean
): String {
    if (lines.isEmpty() || selectedIndices.isEmpty()) return ""
    val output = ArrayList<String>(selectedIndices.size * 3)
    for (idx in selectedIndices.sorted()) {
        val line = lines.getOrNull(idx) ?: continue
        val original = line.text.trim()
        if (original.isNotEmpty()) {
            output.add(original)
        }
        if (includeTranslation) {
            val trans = line.translation?.trim()
            if (!trans.isNullOrEmpty()) {
                output.add(trans)
            }
        }
        if (includeRomaji) {
            val roma = line.romaji?.trim()
            if (!roma.isNullOrEmpty()) {
                output.add(roma)
            }
        }
    }
    return output.joinToString("\n")
}

internal fun copyOriginalTextToClipboard(
    context: Context,
    label: String,
    text: String,
    toastMessage: String
): Boolean {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return false
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
    clipboard.setPrimaryClip(ClipData.newPlainText(label, trimmed))
    Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
    return true
}

@Composable
private fun LyricTranslateToggleButton(
    hasTranslation: Boolean,
    hasRomaji: Boolean,
    showTranslation: Boolean,
    showRomaji: Boolean,
    onToggleTranslation: () -> Unit,
    onToggleRomaji: () -> Unit,
    palette: PlayerExpressivePalette,
    modifier: Modifier = Modifier
) {
    val mode = resolveLyricTranslateButtonMode(hasTranslation, hasRomaji)
    if (mode == LyricTranslateButtonMode.HIDDEN) return

    var menuExpanded by remember { mutableStateOf(false) }
    val isActive = when (mode) {
        LyricTranslateButtonMode.DIRECT_TRANSLATION -> showTranslation
        LyricTranslateButtonMode.DIRECT_ROMAJI -> showRomaji
        LyricTranslateButtonMode.MENU_BOTH -> showTranslation || showRomaji
        LyricTranslateButtonMode.HIDDEN -> false
    }

    Box(modifier = modifier) {
        Surface(
            onClick = {
                when (mode) {
                    LyricTranslateButtonMode.DIRECT_TRANSLATION -> onToggleTranslation()
                    LyricTranslateButtonMode.DIRECT_ROMAJI -> onToggleRomaji()
                    LyricTranslateButtonMode.MENU_BOTH -> menuExpanded = true
                    LyricTranslateButtonMode.HIDDEN -> Unit
                }
            },
            shape = CircleShape,
            color = if (isActive) palette.secondaryButtonContainer else Color.Transparent,
            modifier = Modifier.size(48.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Rounded.Translate,
                    contentDescription = when (mode) {
                        LyricTranslateButtonMode.DIRECT_TRANSLATION -> "翻译开关"
                        LyricTranslateButtonMode.DIRECT_ROMAJI -> "注音开关"
                        LyricTranslateButtonMode.MENU_BOTH -> "翻译与注音开关"
                        LyricTranslateButtonMode.HIDDEN -> ""
                    },
                    tint = if (isActive) palette.onSecondaryButton else palette.secondaryTextColor
                )
            }
        }

        if (mode == LyricTranslateButtonMode.MENU_BOTH) {
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = palette.cardSurfaceColor.copy(alpha = 0.96f),
                modifier = Modifier.testTag("lyric_translate_romaji_menu")
            ) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = "翻译",
                            color = palette.primaryTextColor,
                            fontWeight = if (showTranslation) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    trailingIcon = {
                        if (showTranslation) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = "已开启翻译",
                                tint = palette.playedLyricColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    onClick = {
                        onToggleTranslation()
                        menuExpanded = false
                    },
                    modifier = Modifier.testTag("menu_toggle_lyric_translation")
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            text = "注音",
                            color = palette.primaryTextColor,
                            fontWeight = if (showRomaji) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    trailingIcon = {
                        if (showRomaji) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = "已开启注音",
                                tint = palette.playedLyricColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    onClick = {
                        onToggleRomaji()
                        menuExpanded = false
                    },
                    modifier = Modifier.testTag("menu_toggle_lyric_romaji")
                )
            }
        }
    }
}

@Composable
private fun playerSwitchColors(palette: PlayerExpressivePalette): SwitchColors = SwitchDefaults.colors(
    checkedThumbColor = palette.onPrimaryButton,
    checkedTrackColor = palette.primaryButtonContainer,
    checkedBorderColor = palette.primaryButtonContainer,
    uncheckedThumbColor = palette.secondaryTextColor,
    uncheckedTrackColor = palette.secondaryButtonContainer.copy(alpha = 0.65f),
    uncheckedBorderColor = palette.cardOutlineColor.copy(alpha = 0.55f),
    disabledCheckedThumbColor = palette.onPrimaryButton.copy(alpha = 0.5f),
    disabledCheckedTrackColor = palette.primaryButtonContainer.copy(alpha = 0.4f),
    disabledUncheckedThumbColor = palette.secondaryTextColor.copy(alpha = 0.4f),
    disabledUncheckedTrackColor = palette.secondaryButtonContainer.copy(alpha = 0.3f),
    disabledUncheckedBorderColor = palette.cardOutlineColor.copy(alpha = 0.25f)
)
