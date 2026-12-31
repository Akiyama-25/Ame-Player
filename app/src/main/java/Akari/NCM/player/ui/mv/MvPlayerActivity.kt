package Akari.NCM.player.ui.mv

import Akari.NCM.player.core.MvDetail
import Akari.NCM.player.core.MvResolution
import Akari.NCM.player.ui.theme.AmePlayerTheme
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import Akari.NCM.player.ui.theme.EdgeToEdgeDialogWindowEffect
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.util.UnstableApi
import coil.compose.AsyncImage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlin.math.abs

@UnstableApi
@AndroidEntryPoint
class MvPlayerActivity : ComponentActivity() {

    private val viewModel: MvPlayerViewModel by viewModels()

    private val isLandscapeState = mutableStateOf(false)
    private val isInPipState = mutableStateOf(false)

    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_PIP_TOGGLE_PLAY) {
                viewModel.togglePlayPause()
                updatePipParams()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = androidx.activity.SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        val startLandscape = intent?.getBooleanExtra(EXTRA_START_LANDSCAPE, false) == true
        if (startLandscape) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        isLandscapeState.value = startLandscape || resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        updateSystemBars(isLandscapeState.value)

        ContextCompat.registerReceiver(
            this,
            pipActionReceiver,
            IntentFilter(ACTION_PIP_TOGGLE_PLAY),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        handleIntent(intent)

        setContent {
            AmePlayerTheme {
                val state by viewModel.uiState.collectAsState()
                val isLandscape by isLandscapeState
                val isInPip by isInPipState

                LaunchedEffect(state.isPlaying) {
                    if (isInPip) updatePipParams()
                }

                MvPlayerScreen(
                    state = state,
                    isLandscape = isLandscape,
                    isInPip = isInPip,
                    onAttachSurface = { viewModel.attachSurfaceView(it) },
                    onDetachSurface = { viewModel.detachSurfaceView(it) },
                    onBack = {
                        if (isLandscape) {
                            toggleOrientation()
                        } else {
                            finish()
                        }
                    },
                    onTogglePlayPause = { viewModel.togglePlayPause() },
                    onSeekTo = { viewModel.seekTo(it) },
                    onSwitchResolution = { br, rememberDefault ->
                        viewModel.switchResolution(br, rememberDefault)
                    },
                    onToggleFullscreen = { toggleOrientation() },
                    onEnterPip = { enterPipIfPossible() },
                    onGetBrightnessFraction = { currentBrightnessFraction() },
                    onSetBrightnessFraction = { fraction -> setBrightnessFraction(fraction) },
                    onGetVolumeFraction = { currentMediaVolumeFraction() },
                    onSetVolumeFraction = { fraction -> setMediaVolumeFraction(fraction) },
                    onSelectSimiMv = { mv ->
                        viewModel.loadMv(
                            mvId = mv.id,
                            fallbackTitle = mv.name,
                            fallbackArtist = mv.artistName
                        )
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val mvId = intent?.getLongExtra(EXTRA_MV_ID, 0L) ?: 0L
        val title = intent?.getStringExtra(EXTRA_FALLBACK_TITLE).orEmpty()
        val artist = intent?.getStringExtra(EXTRA_FALLBACK_ARTIST).orEmpty()
        val initialPos = intent?.getLongExtra(EXTRA_INITIAL_POSITION_MS, 0L) ?: 0L
        if (mvId > 0L) {
            viewModel.loadMv(mvId, title, artist, initialPos)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        isLandscapeState.value = landscape
        updateSystemBars(landscape)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (viewModel.uiState.value.isPlaying) {
            enterPipIfPossible()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipState.value = isInPictureInPictureMode
        updateSystemBars(isLandscapeState.value && !isInPictureInPictureMode)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(pipActionReceiver) }
        super.onDestroy()
    }

    private fun toggleOrientation() {
        requestedOrientation = if (isLandscapeState.value) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun updateSystemBars(fullscreen: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (fullscreen) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun enterPipIfPossible() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching {
            enterPictureInPictureMode(buildPipParams())
        }
    }

    private fun updatePipParams() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching {
            setPictureInPictureParams(buildPipParams())
        }
    }

    private fun buildPipParams(): PictureInPictureParams {
        val state = viewModel.uiState.value
        val w = state.videoWidth.coerceAtLeast(16)
        val h = state.videoHeight.coerceAtLeast(9)
        val ratio = Rational(w, h).let {
            val f = it.toFloat()
            if (f in 0.42f..2.38f) it else Rational(16, 9)
        }
        val toggleIntent = PendingIntent.getBroadcast(
            this,
            1001,
            Intent(ACTION_PIP_TOGGLE_PLAY).setPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val iconRes = if (state.isPlaying) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
        }
        val title = if (state.isPlaying) "暂停" else "播放"
        val action = RemoteAction(Icon.createWithResource(this, iconRes), title, title, toggleIntent)
        return PictureInPictureParams.Builder()
            .setAspectRatio(ratio)
            .setActions(listOf(action))
            .build()
    }

    private fun currentBrightnessFraction(): Float {
        val current = window.attributes.screenBrightness
        return if (current < 0f) 0.5f else current.coerceIn(0.05f, 1.0f)
    }

    private fun setBrightnessFraction(targetFraction: Float): Int {
        val lp = window.attributes
        val next = targetFraction.coerceIn(0.05f, 1.0f)
        lp.screenBrightness = next
        window.attributes = lp
        return (next * 100f).toInt()
    }

    private fun currentMediaVolumeFraction(): Float {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return 0.5f
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val current = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        return (current.toFloat() / max.toFloat()).coerceIn(0f, 1f)
    }

    private fun setMediaVolumeFraction(targetFraction: Float): Int {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return 50
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val next = kotlin.math.round(targetFraction.coerceIn(0f, 1f) * max).toInt().coerceIn(0, max)
        if (next != am.getStreamVolume(AudioManager.STREAM_MUSIC)) {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
        }
        return (next * 100) / max
    }

    companion object {
        const val EXTRA_MV_ID = "extra_mv_id"
        const val EXTRA_FALLBACK_TITLE = "extra_fallback_title"
        const val EXTRA_FALLBACK_ARTIST = "extra_fallback_artist"
        const val EXTRA_INITIAL_POSITION_MS = "extra_initial_position_ms"
        const val EXTRA_START_LANDSCAPE = "extra_start_landscape"
        private const val ACTION_PIP_TOGGLE_PLAY = "Akari.NCM.player.action.MV_PIP_TOGGLE_PLAY"

        fun createIntent(
            context: Context,
            mvId: Long,
            title: String = "",
            artist: String = "",
            initialPositionMs: Long = 0L,
            startLandscape: Boolean = false
        ): Intent {
            return Intent(context, MvPlayerActivity::class.java).apply {
                putExtra(EXTRA_MV_ID, mvId)
                putExtra(EXTRA_FALLBACK_TITLE, title)
                putExtra(EXTRA_FALLBACK_ARTIST, artist)
                putExtra(EXTRA_INITIAL_POSITION_MS, initialPositionMs)
                putExtra(EXTRA_START_LANDSCAPE, startLandscape)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MvPlayerScreen(
    state: MvPlayerUiState,
    isLandscape: Boolean,
    isInPip: Boolean,
    onAttachSurface: (SurfaceView) -> Unit,
    onDetachSurface: (SurfaceView) -> Unit,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSwitchResolution: (Int, Boolean) -> Unit,
    onToggleFullscreen: () -> Unit,
    onEnterPip: () -> Unit,
    onGetBrightnessFraction: () -> Float,
    onSetBrightnessFraction: (Float) -> Int,
    onGetVolumeFraction: () -> Float,
    onSetVolumeFraction: (Float) -> Int,
    onSelectSimiMv: (MvDetail) -> Unit
) {
    var controlsVisible by remember { mutableStateOf(true) }
    var interactionTick by remember { mutableIntStateOf(0) }
    var isSliderDragging by remember { mutableStateOf(false) }
    var showResolutionSheet by remember { mutableStateOf(false) }
    var descExpanded by remember { mutableStateOf(false) }
    var gestureHintText by remember { mutableStateOf<String?>(null) }

    // pointerInput 仅按横竖屏/画中画重建，避免播放进度每 250ms 刷新时取消正在进行的拖动手势
    val latestPositionMs by rememberUpdatedState(state.currentPositionMs)
    val latestDurationMs by rememberUpdatedState(state.durationMs)
    val latestOnTogglePlayPause by rememberUpdatedState(onTogglePlayPause)
    val latestOnSeekTo by rememberUpdatedState(onSeekTo)
    val latestGetBrightnessFraction by rememberUpdatedState(onGetBrightnessFraction)
    val latestSetBrightnessFraction by rememberUpdatedState(onSetBrightnessFraction)
    val latestGetVolumeFraction by rememberUpdatedState(onGetVolumeFraction)
    val latestSetVolumeFraction by rememberUpdatedState(onSetVolumeFraction)

    LaunchedEffect(controlsVisible, interactionTick, state.isPlaying, isInPip, isSliderDragging) {
        if (isInPip) {
            controlsVisible = false
            return@LaunchedEffect
        }
        if (controlsVisible && state.isPlaying && !isSliderDragging) {
            delay(3000L)
            controlsVisible = false
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = if (isLandscape || isInPip) Color.Black else MaterialTheme.colorScheme.background
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            val videoBoxModifier = if (isLandscape || isInPip) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .aspectRatio(16f / 9f)
            }

            Box(
                modifier = videoBoxModifier
                    .background(Color.Black)
                    .pointerInput(isLandscape, isInPip) {
                        if (isInPip) return@pointerInput
                        detectTapGestures(
                            onTap = {
                                controlsVisible = !controlsVisible
                                interactionTick++
                            },
                            onDoubleTap = {
                                latestOnTogglePlayPause()
                                interactionTick++
                            }
                        )
                    }
                    .pointerInput(isLandscape, isInPip) {
                        if (!isLandscape || isInPip) return@pointerInput
                        var mode = 0 // 0=none, 1=seek, 2=brightness, 3=volume
                        var accumX = 0f
                        var accumY = 0f
                        var seekStartPos = 0L
                        var pendingSeekTargetMs = -1L
                        var startBrightness = 0.5f
                        var startVolume = 0.5f
                        try {
                            detectDragGestures(
                                onDragStart = {
                                    mode = 0
                                    accumX = 0f
                                    accumY = 0f
                                    seekStartPos = latestPositionMs
                                    pendingSeekTargetMs = -1L
                                    startBrightness = latestGetBrightnessFraction()
                                    startVolume = latestGetVolumeFraction()
                                },
                                onDragEnd = {
                                    if (mode == 1 && latestDurationMs > 0L) {
                                        val targetMs = if (pendingSeekTargetMs >= 0L) {
                                            pendingSeekTargetMs
                                        } else {
                                            computeMvGestureSeekTargetMs(
                                                startPositionMs = seekStartPos,
                                                durationMs = latestDurationMs,
                                                dragDeltaX = accumX,
                                                containerWidthPx = size.width
                                            )
                                        }
                                        latestOnSeekTo(targetMs)
                                        interactionTick++
                                    }
                                    gestureHintText = null
                                    pendingSeekTargetMs = -1L
                                    mode = 0
                                },
                                onDragCancel = {
                                    gestureHintText = null
                                    pendingSeekTargetMs = -1L
                                    mode = 0
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    accumX += dragAmount.x
                                    accumY += dragAmount.y
                                    if (mode == 0) {
                                        if (abs(accumX) > 24f || abs(accumY) > 24f) {
                                            mode = if (abs(accumX) >= abs(accumY)) {
                                                1
                                            } else if (change.position.x < size.width / 2f) {
                                                2
                                            } else {
                                                3
                                            }
                                        }
                                    }
                                    when (mode) {
                                        1 -> {
                                            val duration = latestDurationMs
                                            val preview = computeMvGestureSeekTargetMs(
                                                startPositionMs = seekStartPos,
                                                durationMs = duration,
                                                dragDeltaX = accumX,
                                                containerWidthPx = size.width
                                            )
                                            pendingSeekTargetMs = preview
                                            gestureHintText = "${formatMvTime(preview)} / ${formatMvTime(duration)}"
                                        }
                                        2 -> {
                                            val target = startBrightness + (-accumY / size.height.coerceAtLeast(1))
                                            val pct = latestSetBrightnessFraction(target)
                                            gestureHintText = "亮度 $pct%"
                                        }
                                        3 -> {
                                            val target = startVolume + (-accumY / size.height.coerceAtLeast(1))
                                            val pct = latestSetVolumeFraction(target)
                                            gestureHintText = "音量 $pct%"
                                        }
                                    }
                                }
                            )
                        } finally {
                            gestureHintText = null
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                val videoRatio = if (state.videoWidth > 0 && state.videoHeight > 0) {
                    (state.videoWidth.toFloat() / state.videoHeight.toFloat()).coerceIn(0.5f, 2.6f)
                } else {
                    16f / 9f
                }

                var surfaceRef by remember { mutableStateOf<SurfaceView?>(null) }
                DisposableEffect(Unit) {
                    onDispose {
                        surfaceRef?.let { onDetachSurface(it) }
                    }
                }
                AndroidView(
                    factory = { ctx ->
                        SurfaceView(ctx).also { sv ->
                            surfaceRef = sv
                            onAttachSurface(sv)
                        }
                    },
                    modifier = Modifier
                        .aspectRatio(videoRatio)
                        .fillMaxSize()
                )

                if (state.isLoading || state.isBuffering || state.isCalculatingLoudness) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(36.dp))
                        if (state.isCalculatingLoudness) {
                            Text(
                                text = "正在计算 MV 响度...",
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xB3000000))
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                                    .testTag("mv_loudness_calculating_hint")
                            )
                        }
                    }
                }

                if (state.errorMessage != null && !state.isLoading) {
                    Text(
                        text = state.errorMessage,
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xB3000000))
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }

                if (gestureHintText != null && !isInPip) {
                    Text(
                        text = gestureHintText.orEmpty(),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xB3000000))
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }

                // 覆盖控制栏（PiP 时完全隐藏）
                androidx.compose.animation.AnimatedVisibility(
                    visible = controlsVisible && !isInPip,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.fillMaxSize()
                ) {
                    MvVideoOverlayControls(
                        state = state,
                        isLandscape = isLandscape,
                        onBack = onBack,
                        onTogglePlayPause = {
                            interactionTick++
                            onTogglePlayPause()
                        },
                        onSeekTo = {
                            interactionTick++
                            onSeekTo(it)
                        },
                        onScrubbingChanged = { dragging ->
                            isSliderDragging = dragging
                            if (!dragging) interactionTick++
                        },
                        onOpenResolutionSheet = {
                            interactionTick++
                            showResolutionSheet = true
                        },
                        onToggleFullscreen = {
                            interactionTick++
                            onToggleFullscreen()
                        },
                        onEnterPip = onEnterPip
                    )
                }
            }

            // 竖屏下方信息区与相关 MV 推荐列表
            if (!isLandscape && !isInPip) {
                val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("mv_portrait_info_list"),
                    contentPadding = PaddingValues(
                        start = 18.dp,
                        top = 14.dp,
                        end = 18.dp,
                        bottom = navBarBottom + 14.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "mv_header") {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = state.title.ifBlank { "MV 播放" },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            val metaParts = buildList {
                                if (state.artistName.isNotBlank()) add(state.artistName)
                                state.detail?.publishTime?.takeIf { it.isNotBlank() }?.let { add(it) }
                                state.detail?.playCount?.takeIf { it > 0L }?.let { add("${formatPlayCount(it)} 播放") }
                            }
                            if (metaParts.isNotEmpty()) {
                                Text(
                                    text = metaParts.joinToString(" · "),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (state.loudnessState.isEnabled) {
                                val targetStr = String.format(java.util.Locale.US, "%.1f", state.loudnessState.targetLufs)
                                val summaryText = if (state.isCalculatingLoudness) {
                                    "音量均衡 · 目标 $targetStr LUFS · 计算中..."
                                } else {
                                    "音量均衡 · 目标 $targetStr LUFS · ${state.loudnessState.statusSummary}"
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = summaryText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.testTag("mv_loudness_status")
                                )
                            }
                            val desc = state.detail?.description.orEmpty().trim()
                            if (desc.isNotBlank()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = if (descExpanded) Int.MAX_VALUE else 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.clickable { descExpanded = !descExpanded }
                                )
                            }
                        }
                    }

                    if (state.simiMvs.isNotEmpty()) {
                        item(key = "simi_header") {
                            Text(
                                text = "相关 MV",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                        items(state.simiMvs, key = { it.id }) { mv ->
                            SimiMvRow(mv = mv, onClick = { onSelectSimiMv(mv) })
                        }
                    }
                }
            }
        }
    }

    if (showResolutionSheet) {
        var rememberDefault by remember { mutableStateOf(false) }
        ModalBottomSheet(
            onDismissRequest = { showResolutionSheet = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = { BottomSheetDefaults.DragHandle() },
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
        ) {
            EdgeToEdgeDialogWindowEffect()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = "切换 MV 清晰度",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(10.dp))
                val options = state.availableResolutions.ifEmpty { MvResolution.ORDERED_DESC.map { it.value } }
                options.forEach { br ->
                    val res = MvResolution.fromValue(br)
                    val selected = br == state.currentResolution
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.secondaryContainer
                                else Color.Transparent
                            )
                            .clickable {
                                showResolutionSheet = false
                                onSwitchResolution(br, rememberDefault)
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = res.label,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        if (selected) {
                            Text(
                                text = "当前",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { rememberDefault = !rememberDefault }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = rememberDefault, onCheckedChange = { rememberDefault = it })
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("记住为当前网络默认清晰度", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun MvVideoOverlayControls(
    state: MvPlayerUiState,
    isLandscape: Boolean,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onScrubbingChanged: (Boolean) -> Unit,
    onOpenResolutionSheet: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onEnterPip: () -> Unit
) {
    var draggingProgress by remember { mutableFloatStateOf(-1f) }
    DisposableEffect(Unit) {
        onDispose { onScrubbingChanged(false) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0x99000000),
                        Color.Transparent,
                        Color(0xB3000000)
                    )
                )
            )
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        // 顶栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Text(
                text = state.title,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onOpenResolutionSheet,
                modifier = Modifier.testTag("mv_resolution_pill")
            ) {
                Text(
                    text = MvResolution.fromValue(state.currentResolution).shortLabel,
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                IconButton(onClick = onEnterPip) {
                    Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = "画中画", tint = Color.White)
                }
            }
        }

        // 中心播放/暂停
        IconButton(
            onClick = onTogglePlayPause,
            modifier = Modifier
                .align(Alignment.Center)
                .size(54.dp)
                .clip(CircleShape)
                .background(Color(0x66000000))
        ) {
            Icon(
                imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (state.isPlaying) "暂停" else "播放",
                tint = Color.White,
                modifier = Modifier.size(34.dp)
            )
        }

        // 底栏进度与全屏切换
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val safeDuration = state.durationMs.coerceAtLeast(1L)
            val displayFraction = if (draggingProgress >= 0f) {
                draggingProgress
            } else {
                (state.currentPositionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
            }
            val displayPosMs = (displayFraction * safeDuration).toLong()

            Text(
                text = formatMvTime(displayPosMs),
                color = Color.White,
                fontSize = 11.sp
            )
            Slider(
                value = displayFraction,
                onValueChange = {
                    if (draggingProgress < 0f) {
                        onScrubbingChanged(true)
                    }
                    draggingProgress = it
                },
                onValueChangeFinished = {
                    if (draggingProgress >= 0f) {
                        onSeekTo((draggingProgress * safeDuration).toLong())
                        draggingProgress = -1f
                    }
                    onScrubbingChanged(false)
                },
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = Color.White,
                    inactiveTrackColor = Color.White.copy(alpha = 0.3f)
                ),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
            )
            Text(
                text = formatMvTime(state.durationMs),
                color = Color.White,
                fontSize = 11.sp
            )
            IconButton(onClick = onToggleFullscreen) {
                Icon(
                    imageVector = if (isLandscape) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                    contentDescription = if (isLandscape) "退出全屏" else "全屏",
                    tint = Color.White
                )
            }
        }
    }
}

@Composable
private fun SimiMvRow(mv: MvDetail, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(128.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        ) {
            if (!mv.coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = mv.coverUrl,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }
            if (mv.durationMs > 0L) {
                Text(
                    text = formatMvTime(mv.durationMs),
                    color = Color.White,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0x99000000))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = mv.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = mv.artistName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

internal fun computeMvGestureSeekTargetMs(
    startPositionMs: Long,
    durationMs: Long,
    dragDeltaX: Float,
    containerWidthPx: Int,
    fullWidthSpanMs: Long = 90_000L
): Long {
    val safeDuration = durationMs.coerceAtLeast(0L)
    if (safeDuration <= 0L) return 0L
    val safeWidth = containerWidthPx.coerceAtLeast(1)
    val deltaMs = (dragDeltaX / safeWidth.toFloat() * fullWidthSpanMs.toFloat()).toLong()
    return (startPositionMs + deltaMs).coerceIn(0L, safeDuration)
}

private fun formatMvTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%02d:%02d".format(min, sec)
}

private fun formatPlayCount(count: Long): String = when {
    count >= 100_000_000L -> String.format("%.1f亿", count / 100_000_000.0)
    count >= 10_000L -> String.format("%.1f万", count / 10_000.0)
    else -> count.toString()
}
