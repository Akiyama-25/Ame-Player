package Akari.NCM.player.ui.component

import Akari.NCM.player.R
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlayerController
import Akari.NCM.player.core.PlayerState
import Akari.NCM.player.core.RepeatMode
import Akari.NCM.player.data.DynamicBgFillMode
import Akari.NCM.player.data.PlayerBackgroundMode
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.player.video.PlayerDynamicBgController
import android.graphics.Matrix
import android.view.TextureView
import androidx.compose.ui.viewinterop.AndroidView
import Akari.NCM.player.ui.theme.LocalSystemBarAppearanceController
import Akari.NCM.player.ui.theme.PlayerExpressivePalette
import Akari.NCM.player.ui.theme.blend
import Akari.NCM.player.ui.theme.buildPlayerExpressivePalette
import Akari.NCM.player.ui.theme.extractAverageColorFromBitmap
import Akari.NCM.player.ui.theme.extractBottomStripAverageColor
import Akari.NCM.player.ui.theme.extractSeedColorFromBitmap
import Akari.NCM.player.ui.theme.extractTopStripAverageColor
import Akari.NCM.player.ui.theme.rememberIsDarkTheme
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import coil.compose.AsyncImage
import coil.imageLoader
import coil.memory.MemoryCache
import coil.request.ImageRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val DrawerEaseInOut = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
private val NeutralCoverLoadingSeed = Color(0xFF707580)

internal data class ExtractedCoverColors(
    val seed: Color,
    val avg: Color,
    val topAvg: Color,
    val bottomAvg: Color
)

internal object CoverPaletteCache {
    private val cache = LruCache<String, ExtractedCoverColors>(64)

    @Synchronized
    fun get(url: String): ExtractedCoverColors? = cache.get(url)

    @Synchronized
    fun put(url: String, colors: ExtractedCoverColors) {
        cache.put(url, colors)
    }

    @Synchronized
    fun clear() {
        cache.evictAll()
    }
}

private fun extractColorsFromBitmap(
    bmp: Bitmap,
    fallbackSeed: Color
): ExtractedCoverColors {
    val seed = extractSeedColorFromBitmap(bmp, fallbackSeed)
    val avg = extractAverageColorFromBitmap(bmp, Color(0xFF16161D))
    val topAvg = extractTopStripAverageColor(bmp, avg)
    val bottomAvg = extractBottomStripAverageColor(bmp, avg)
    return ExtractedCoverColors(seed, avg, topAvg, bottomAvg)
}

private fun tryExtractFromCoilMemoryCache(
    context: Context,
    url: String,
    fallbackSeed: Color
): ExtractedCoverColors? = runCatching {
    val bmp = context.imageLoader.memoryCache?.get(MemoryCache.Key(url))?.bitmap ?: return@runCatching null
    if (bmp.isRecycled) return@runCatching null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bmp.config == Bitmap.Config.HARDWARE) {
        return@runCatching null
    }
    extractColorsFromBitmap(bmp, fallbackSeed).also {
        CoverPaletteCache.put(url, it)
    }
}.getOrNull()

@Composable
fun rememberPlayerCoverPalette(
    rawTrack: PlayableMedia?
): Triple<PlayableMedia?, PlayerExpressivePalette, Boolean> {
    val context = LocalContext.current
    val isDarkTheme = rememberIsDarkTheme()
    val colorVariant by ThemePrefs.colorVariantFlow.collectAsState()
    val contrastLevel by ThemePrefs.contrastLevelFlow.collectAsState()
    val useMaterialBg by ThemePrefs.useMaterialBgFlow.collectAsState()
    val blurCoverBg by ThemePrefs.playerBlurCoverBgFlow.collectAsState()
    val fallbackAccentInt by ThemePrefs.accentColorFlow.collectAsState()
    val defaultSeedColor = remember(fallbackAccentInt) { Color(fallbackAccentInt.toInt()) }

    val initialCoverUrl = rawTrack?.coverUrl?.takeIf { it.isNotEmpty() }
    val initialCached = remember(initialCoverUrl, defaultSeedColor) {
        initialCoverUrl?.let { url ->
            CoverPaletteCache.get(url) ?: tryExtractFromCoilMemoryCache(context, url, defaultSeedColor)
        }
    }

    var displayedTrack by remember { mutableStateOf(rawTrack) }
    var extractedSeedColor by remember {
        mutableStateOf(
            initialCached?.seed
                ?: if (initialCoverUrl != null) NeutralCoverLoadingSeed else defaultSeedColor
        )
    }
    var extractedAvgColor by remember { mutableStateOf(initialCached?.avg) }
    var extractedTopAvgColor by remember { mutableStateOf(initialCached?.topAvg) }
    var extractedBottomAvgColor by remember { mutableStateOf(initialCached?.bottomAvg) }

    LaunchedEffect(rawTrack, defaultSeedColor) {
        val target = rawTrack
        if (target == null) {
            displayedTrack = null
            extractedSeedColor = defaultSeedColor
            extractedAvgColor = null
            extractedTopAvgColor = null
            extractedBottomAvgColor = null
        } else {
            val url = target.coverUrl
            if (!url.isNullOrEmpty()) {
                val cached = CoverPaletteCache.get(url)
                    ?: tryExtractFromCoilMemoryCache(context, url, defaultSeedColor)
                val extracted = cached ?: withTimeoutOrNull(650) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val request = ImageRequest.Builder(context)
                                .data(url)
                                .allowHardware(false)
                                .size(128, 128)
                                .build()
                            val result = context.imageLoader.execute(request)
                            val bmp = (result.drawable as? BitmapDrawable)?.bitmap
                            if (bmp != null) {
                                extractColorsFromBitmap(bmp, defaultSeedColor).also {
                                    CoverPaletteCache.put(url, it)
                                }
                            } else null
                        }.getOrNull()
                    }
                }
                if (extracted != null) {
                    extractedSeedColor = extracted.seed
                    extractedAvgColor = extracted.avg
                    extractedTopAvgColor = extracted.topAvg
                    extractedBottomAvgColor = extracted.bottomAvg
                } else {
                    extractedSeedColor = defaultSeedColor
                    extractedAvgColor = null
                    extractedTopAvgColor = null
                    extractedBottomAvgColor = null
                }
            } else {
                extractedSeedColor = defaultSeedColor
                extractedAvgColor = null
                extractedTopAvgColor = null
                extractedBottomAvgColor = null
            }
            displayedTrack = target
        }
    }

    val animatedSeedColor by animateColorAsState(
        targetValue = extractedSeedColor,
        animationSpec = tween(480, easing = FastOutSlowInEasing),
        label = "PlayerCoverSeedColor"
    )
    val animatedAvgColor by animateColorAsState(
        targetValue = extractedAvgColor ?: Color(0xFF16161D),
        animationSpec = tween(480, easing = FastOutSlowInEasing),
        label = "PlayerCoverAvgColor"
    )
    val animatedTopAvgColor by animateColorAsState(
        targetValue = extractedTopAvgColor ?: extractedAvgColor ?: Color(0xFF16161D),
        animationSpec = tween(480, easing = FastOutSlowInEasing),
        label = "PlayerCoverTopAvgColor"
    )
    val animatedBottomAvgColor by animateColorAsState(
        targetValue = extractedBottomAvgColor ?: extractedAvgColor ?: Color(0xFF16161D),
        animationSpec = tween(480, easing = FastOutSlowInEasing),
        label = "PlayerCoverBottomAvgColor"
    )

    val targetPalette = remember(
        animatedSeedColor,
        animatedAvgColor,
        animatedTopAvgColor,
        animatedBottomAvgColor,
        extractedAvgColor,
        extractedTopAvgColor,
        extractedBottomAvgColor,
        isDarkTheme,
        colorVariant,
        contrastLevel,
        blurCoverBg,
        useMaterialBg
    ) {
        buildPlayerExpressivePalette(
            coverSeedColor = animatedSeedColor,
            coverAverageColor = if (extractedAvgColor != null) animatedAvgColor else null,
            darkTheme = isDarkTheme,
            variant = colorVariant,
            contrastLevel = contrastLevel,
            blurCoverBackground = blurCoverBg,
            useMaterialBackground = useMaterialBg,
            coverTopAverageColor = if (extractedTopAvgColor != null) animatedTopAvgColor else null,
            coverBottomAverageColor = if (extractedBottomAvgColor != null) animatedBottomAvgColor else null
        )
    }

    val palette = animatePlayerExpressivePalette(
        target = targetPalette,
        durationMs = PLAYER_BLUR_BG_TRANSITION_MS
    )

    return Triple(displayedTrack ?: rawTrack, palette, blurCoverBg)
}

const val PLAYER_BLUR_BG_TRANSITION_MS = 500

@Composable
private fun animatePlayerExpressivePalette(
    target: PlayerExpressivePalette,
    durationMs: Int = PLAYER_BLUR_BG_TRANSITION_MS
): PlayerExpressivePalette {
    val spec = remember(durationMs) {
        tween<Color>(durationMillis = durationMs, easing = FastOutSlowInEasing)
    }
    val effectiveBackgroundColor by animateColorAsState(target.effectiveBackgroundColor, spec, label = "PaletteEffectiveBg")
    val primaryButtonContainer by animateColorAsState(target.primaryButtonContainer, spec, label = "PalettePrimaryBtn")
    val onPrimaryButton by animateColorAsState(target.onPrimaryButton, spec, label = "PaletteOnPrimaryBtn")
    val secondaryButtonContainer by animateColorAsState(target.secondaryButtonContainer, spec, label = "PaletteSecondaryBtn")
    val onSecondaryButton by animateColorAsState(target.onSecondaryButton, spec, label = "PaletteOnSecondaryBtn")
    val tertiaryAccentContainer by animateColorAsState(target.tertiaryAccentContainer, spec, label = "PaletteTertiaryAccent")
    val onTertiaryAccent by animateColorAsState(target.onTertiaryAccent, spec, label = "PaletteOnTertiaryAccent")
    val playedLyricColor by animateColorAsState(target.playedLyricColor, spec, label = "PalettePlayedLyric")
    val unplayedLyricColor by animateColorAsState(target.unplayedLyricColor, spec, label = "PaletteUnplayedLyric")
    val primaryTextColor by animateColorAsState(target.primaryTextColor, spec, label = "PalettePrimaryText")
    val secondaryTextColor by animateColorAsState(target.secondaryTextColor, spec, label = "PaletteSecondaryText")
    val sliderActiveColor by animateColorAsState(target.sliderActiveColor, spec, label = "PaletteSliderActive")
    val sliderInactiveColor by animateColorAsState(target.sliderInactiveColor, spec, label = "PaletteSliderInactive")
    val cardSurfaceColor by animateColorAsState(target.cardSurfaceColor, spec, label = "PaletteCardSurface")
    val cardOutlineColor by animateColorAsState(target.cardOutlineColor, spec, label = "PaletteCardOutline")
    val statusBarBackgroundColor by animateColorAsState(target.statusBarBackgroundColor, spec, label = "PaletteStatusBarBg")
    val navigationBarBackgroundColor by animateColorAsState(target.navigationBarBackgroundColor, spec, label = "PaletteNavBarBg")

    return target.copy(
        effectiveBackgroundColor = effectiveBackgroundColor,
        primaryButtonContainer = primaryButtonContainer,
        onPrimaryButton = onPrimaryButton,
        secondaryButtonContainer = secondaryButtonContainer,
        onSecondaryButton = onSecondaryButton,
        tertiaryAccentContainer = tertiaryAccentContainer,
        onTertiaryAccent = onTertiaryAccent,
        playedLyricColor = playedLyricColor,
        unplayedLyricColor = unplayedLyricColor,
        primaryTextColor = primaryTextColor,
        secondaryTextColor = secondaryTextColor,
        sliderActiveColor = sliderActiveColor,
        sliderInactiveColor = sliderInactiveColor,
        cardSurfaceColor = cardSurfaceColor,
        cardOutlineColor = cardOutlineColor,
        statusBarBackgroundColor = statusBarBackgroundColor,
        navigationBarBackgroundColor = navigationBarBackgroundColor
    )
}

@Composable
fun PlayerBackgroundLayer(
    coverUrl: String?,
    blurCoverBg: Boolean,
    palette: PlayerExpressivePalette,
    dynamicBgController: PlayerDynamicBgController? = null,
    backgroundMode: PlayerBackgroundMode = if (blurCoverBg) PlayerBackgroundMode.BLUR_COVER else PlayerBackgroundMode.SOLID_THEME,
    dynamicBgFillMode: DynamicBgFillMode = DynamicBgFillMode.CROP_FILL,
    isInlineMvActive: Boolean = false
) {
    var retainedCoverUrl by remember { mutableStateOf(coverUrl) }
    if (coverUrl != null) {
        retainedCoverUrl = coverUrl
    }

    val isDynamicVideoMode = backgroundMode == PlayerBackgroundMode.DYNAMIC_VIDEO && dynamicBgController != null
    val showBlurBase = (blurCoverBg || isDynamicVideoMode) && coverUrl != null

    val blurOverlayAlpha by animateFloatAsState(
        targetValue = if (showBlurBase) 1f else 0f,
        animationSpec = tween(
            durationMillis = PLAYER_BLUR_BG_TRANSITION_MS,
            easing = FastOutSlowInEasing
        ),
        label = "PlayerBlurCoverBgAlpha"
    )
    val animatedBgColor by animateColorAsState(
        targetValue = palette.effectiveBackgroundColor,
        animationSpec = tween(
            durationMillis = PLAYER_BLUR_BG_TRANSITION_MS,
            easing = FastOutSlowInEasing
        ),
        label = "PlayerBackgroundLayerBaseColor"
    )

    val dynamicBgState = dynamicBgController?.uiState?.collectAsState()?.value
    val isCanvasRendered = isDynamicVideoMode &&
        !isInlineMvActive &&
        dynamicBgState?.sourceType == Akari.NCM.player.player.video.DynamicBgSourceType.DYNAMIC_COVER &&
        dynamicBgState.isFirstFrameRendered
    val videoOverlayAlpha by animateFloatAsState(
        targetValue = if (isCanvasRendered) 1f else 0f,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "PlayerDynamicVideoBgAlpha"
    )
    val canvasCinchProgress by animateFloatAsState(
        targetValue = if (isInlineMvActive) 1f else 0f,
        animationSpec = tween(durationMillis = 460, easing = FastOutSlowInEasing),
        label = "PlayerCanvasCinchProgress"
    )
    val mvMatteAlpha by animateFloatAsState(
        targetValue = if (isInlineMvActive) 1f else 0f,
        animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing),
        label = "PlayerInlineMvMatteAlpha"
    )

    val effectiveCoverUrl = coverUrl ?: retainedCoverUrl

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(animatedBgColor)
    ) {
        if (blurOverlayAlpha > 0.001f && effectiveCoverUrl != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = blurOverlayAlpha }
                    .testTag("player_blur_cover_overlay")
            ) {
                val blurContext = LocalContext.current
                val downsampledBlurModel = remember(effectiveCoverUrl, blurContext) {
                    ImageRequest.Builder(blurContext)
                        .data(effectiveCoverUrl)
                        .size(96, 96)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(
                    model = downsampledBlurModel,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(20.dp),
                    contentScale = ContentScale.Crop,
                    alpha = 0.82f
                )
            }
        }

        if (isDynamicVideoMode && dynamicBgController != null) {
            var textureRef by remember { mutableStateOf<TextureView?>(null) }
            var textureViewWidth by remember { mutableStateOf(0) }
            var textureViewHeight by remember { mutableStateOf(0) }
            DisposableEffect(dynamicBgController) {
                onDispose {
                    textureRef?.let { dynamicBgController.detachTextureView(it) }
                }
            }
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).also { tv ->
                        tv.isOpaque = false
                        textureRef = tv
                        dynamicBgController.attachTextureView(tv)
                    }
                },
                update = { tv ->
                    val vw = dynamicBgState?.videoWidth ?: 0
                    val vh = dynamicBgState?.videoHeight ?: 0
                    val w = tv.width.takeIf { it > 0 } ?: textureViewWidth
                    val h = tv.height.takeIf { it > 0 } ?: textureViewHeight
                    if (vw > 0 && vh > 0 && w > 0 && h > 0) {
                        // Canvas 动态封面始终全屏 9:16 铺满（绝不缩成中部横条留空）
                        applyDynamicBgMatrix(tv, vw, vh, w, h, DynamicBgFillMode.CROP_FILL)
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { sz ->
                        textureViewWidth = sz.width
                        textureViewHeight = sz.height
                    }
                    .graphicsLayer {
                        alpha = videoOverlayAlpha
                        val scale = 1f - 0.015f * canvasCinchProgress
                        scaleX = scale
                        scaleY = scale
                        if (canvasCinchProgress > 0.001f) {
                            clip = true
                            shape = GenericShape { size, _ ->
                                val topInset = size.height * 0.25f * canvasCinchProgress
                                val bottomInset = size.height * 0.34f * canvasCinchProgress
                                addRect(
                                    Rect(
                                        left = 0f,
                                        top = topInset,
                                        right = size.width,
                                        bottom = (size.height - bottomInset).coerceAtLeast(topInset + 1f)
                                    )
                                )
                            }
                        }
                    }
                    .testTag("player_dynamic_video_overlay")
            )
        }

        if (blurOverlayAlpha > 0.001f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = (blurOverlayAlpha * (1f - videoOverlayAlpha)).coerceIn(0f, 1f) }
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color(0x5206060A),
                                Color(0x7806060A),
                                Color(0xA606060A)
                            )
                        )
                    )
            )
        }

        // Spotify Canvas 护眼暗角渐层：顶部与底部加深确保控件高对比，中部安全区透亮展示 9:16 动态画面
        if (videoOverlayAlpha > 0.001f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = videoOverlayAlpha }
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0xA806060A),
                            0.20f to Color(0x2A06060A),
                            0.56f to Color(0x1806060A),
                            0.78f to Color(0xA606060A),
                            1.0f to Color(0xDE06060A)
                        )
                    )
            )
        }

        // 内嵌 16:9 MV 影院哑光暗色底板（彻底收起模糊底与 Canvas 干扰）
        if (mvMatteAlpha > 0.001f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = mvMatteAlpha }
                    .background(Color(0xFF141418))
                    .testTag("player_inline_mv_matte_backdrop")
            )
        }
    }
}

internal fun applyDynamicBgMatrix(
    textureView: TextureView,
    videoWidth: Int,
    videoHeight: Int,
    viewWidthPx: Int,
    viewHeightPx: Int,
    fillMode: DynamicBgFillMode
) {
    val viewWidth = viewWidthPx.toFloat()
    val viewHeight = viewHeightPx.toFloat()
    if (viewWidth <= 0f || viewHeight <= 0f || videoWidth <= 0 || videoHeight <= 0) return
    val videoRatio = videoWidth.toFloat() / videoHeight.toFloat()
    val viewRatio = viewWidth / viewHeight
    var scaleX = 1f
    var scaleY = 1f
    when (fillMode) {
        DynamicBgFillMode.CROP_FILL -> {
            if (videoRatio > viewRatio) {
                scaleX = videoRatio / viewRatio
            } else {
                scaleY = viewRatio / videoRatio
            }
        }
        DynamicBgFillMode.FIT_WITH_BLUR -> {
            if (videoRatio > viewRatio) {
                scaleY = viewRatio / videoRatio
            } else {
                scaleX = videoRatio / viewRatio
            }
        }
    }
    val matrix = Matrix()
    matrix.setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f)
    textureView.setTransform(matrix)
    textureView.invalidate()
}

class PullDownDrawerState(
    val pullOffsetPx: Animatable<Float, AnimationVector1D>,
    val scope: CoroutineScope,
    val backState: PredictiveBackState,
    val effectiveProgress: Float,
    val effectiveHeightPx: Float,
    val isDismissedByPullDown: Boolean,
    val isDismissedByPredictiveBack: Boolean = false,
    val onUpdateContainerHeight: (Float) -> Unit,
    val onPullDelta: (Float) -> Unit,
    val onPullSettle: (Float) -> Unit
)

@Composable
fun rememberPullDownDrawerState(
    isOpen: Boolean,
    isLandscape: Boolean,
    backEnabled: Boolean = isOpen,
    @Suppress("UNUSED_PARAMETER") label: String = "DrawerParallax",
    onDismiss: () -> Unit
): PullDownDrawerState {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val pullOffsetPx = remember { Animatable(0f) }
    var isDismissedByPullDown by remember { mutableStateOf(false) }
    var isDismissedByPredictiveBack by remember { mutableStateOf(false) }
    var containerHeightPx by remember { mutableFloatStateOf(0f) }
    val fallbackHeightPx = with(density) { 640.dp.toPx() }
    val effectiveHeightPx = containerHeightPx.takeIf { it > 0f } ?: fallbackHeightPx

    val openProgressAnim = remember { Animatable(if (isOpen && !isLandscape) 1f else 0f) }

    val backState = rememberPredictiveBackState(enabled = backEnabled) {
        isDismissedByPredictiveBack = true
        onDismiss()
    }

    LaunchedEffect(isOpen, isLandscape) {
        if (isOpen && !isLandscape) {
            isDismissedByPullDown = false
            isDismissedByPredictiveBack = false
            pullOffsetPx.snapTo(0f)
            openProgressAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(450, easing = DrawerEaseInOut)
            )
        } else {
            if (isDismissedByPullDown || isDismissedByPredictiveBack || backState.isDismissedByGesture) {
                openProgressAnim.snapTo(0f)
                pullOffsetPx.snapTo(0f)
            } else {
                openProgressAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(450, easing = DrawerEaseInOut)
                )
                pullOffsetPx.snapTo(0f)
            }
        }
    }

    val pullDismissFraction = (pullOffsetPx.value / effectiveHeightPx).coerceIn(0f, 1f)
    val effectiveProgress = if (
        isDismissedByPullDown ||
        isDismissedByPredictiveBack ||
        (backState.isDismissedByGesture && !backState.isCommitting)
    ) {
        0f
    } else {
        val easedBack = PredictiveBackEasing.transform(backState.progress.coerceIn(0f, 1f))
        val backRevealFactor = if (backState.isCommitting) {
            (1f - easedBack * 0.85f) * (1f - backState.commitProgress.coerceIn(0f, 1f))
        } else {
            1f - easedBack * 0.85f
        }
        (openProgressAnim.value * backRevealFactor * (1f - pullDismissFraction)).coerceIn(0f, 1f)
    }

    val handlePullDelta: (Float) -> Unit = { deltaY ->
        val nextOffset = (pullOffsetPx.value + deltaY).coerceAtLeast(0f)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            pullOffsetPx.snapTo(nextOffset)
        }
    }

    val handlePullSettle: (Float) -> Unit = { velocityY ->
        scope.launch {
            val currentOffset = pullOffsetPx.value
            val distanceThresholdPx = with(density) { 108.dp.toPx() }
            val velocityThresholdPx = with(density) { 650.dp.toPx() }
            val minDragForFlingPx = with(density) { 20.dp.toPx() }
            val shouldDismiss = currentOffset >= distanceThresholdPx ||
                (velocityY >= velocityThresholdPx && currentOffset >= minDragForFlingPx)
            if (shouldDismiss) {
                pullOffsetPx.animateTo(
                    targetValue = effectiveHeightPx,
                    initialVelocity = velocityY.coerceAtLeast(0f),
                    animationSpec = tween(durationMillis = 220, easing = FastOutLinearInEasing)
                )
                isDismissedByPullDown = true
                onDismiss()
            } else if (currentOffset > 0.5f) {
                pullOffsetPx.animateTo(
                    targetValue = 0f,
                    initialVelocity = velocityY,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            } else {
                pullOffsetPx.snapTo(0f)
            }
        }
    }

    return PullDownDrawerState(
        pullOffsetPx = pullOffsetPx,
        scope = scope,
        backState = backState,
        effectiveProgress = effectiveProgress,
        effectiveHeightPx = effectiveHeightPx,
        isDismissedByPullDown = isDismissedByPullDown,
        isDismissedByPredictiveBack = isDismissedByPredictiveBack,
        onUpdateContainerHeight = { containerHeightPx = it },
        onPullDelta = handlePullDelta,
        onPullSettle = handlePullSettle
    )
}

@Composable
fun rememberDrawerNestedScrollConnection(
    currentPullOffsetPx: () -> Float,
    onPullDelta: (Float) -> Unit,
    onPullSettle: (Float) -> Unit
): NestedScrollConnection {
    return remember(currentPullOffsetPx, onPullDelta, onPullSettle) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val offset = currentPullOffsetPx()
                if (offset > 0f && available.y != 0f) {
                    val consumedY = if (available.y < 0f) {
                        maxOf(available.y, -offset)
                    } else {
                        available.y
                    }
                    onPullDelta(consumedY)
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    onPullDelta(available.y)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (currentPullOffsetPx() > 0f) {
                    onPullSettle(available.y)
                    return available
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (currentPullOffsetPx() > 0f) {
                    onPullSettle(available.y)
                    return available
                }
                return Velocity.Zero
            }
        }
    }
}

internal fun shouldShowDrawerTopCorners(
    isTransitionSettledVisible: Boolean,
    pullOffsetPx: Float
): Boolean = !isTransitionSettledVisible || pullOffsetPx > 0.5f

@Composable
fun PortraitPullDownDrawerOverlay(
    visible: Boolean,
    drawerState: PullDownDrawerState,
    sheetTestTag: String,
    systemBarPalette: PlayerExpressivePalette? = null,
    systemBarOverrideKey: String? = null,
    content: @Composable () -> Unit
) {
    val topCornerRadius = rememberScreenTopCornerRadius()
    val density = LocalDensity.current
    val view = LocalView.current
    val systemBarController = LocalSystemBarAppearanceController.current

    if (systemBarPalette != null && systemBarOverrideKey != null && !view.isInEditMode) {
        val statusBarHeightPx = WindowInsets.statusBars.getTop(density).toFloat()
        val thresholdPx = statusBarHeightPx.coerceAtLeast(with(density) { 24.dp.toPx() }) * 0.5f
        val shouldApplyOverride = visible &&
            !drawerState.isDismissedByPullDown &&
            !drawerState.isDismissedByPredictiveBack &&
            !drawerState.backState.isDismissedByGesture &&
            drawerState.pullOffsetPx.value < thresholdPx

        if (systemBarController != null) {
            DisposableEffect(systemBarController, systemBarOverrideKey) {
                onDispose {
                    systemBarController.clearOverride(systemBarOverrideKey)
                }
            }
            SideEffect {
                if (shouldApplyOverride) {
                    systemBarController.setOverride(
                        key = systemBarOverrideKey,
                        isLightStatusBars = systemBarPalette.isLightStatusBarBackground,
                        isLightNavigationBars = systemBarPalette.isLightNavigationBarBackground
                    )
                } else {
                    systemBarController.clearOverride(systemBarOverrideKey)
                }
            }
        } else if (shouldApplyOverride) {
            SideEffect {
                val window = (view.context as? Activity)?.window ?: return@SideEffect
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = systemBarPalette.isLightStatusBarBackground
                insetsController.isAppearanceLightNavigationBars = systemBarPalette.isLightNavigationBarBackground
            }
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(
            initialOffsetY = { fullHeight -> fullHeight },
            animationSpec = tween(450, easing = DrawerEaseInOut)
        ) + fadeIn(tween(300)),
        exit = if (
            drawerState.backState.isDismissedByGesture ||
            drawerState.isDismissedByPredictiveBack ||
            drawerState.isDismissedByPullDown
        ) {
            ExitTransition.None
        } else {
            slideOutVertically(
                targetOffsetY = { fullHeight -> fullHeight },
                animationSpec = tween(450, easing = DrawerEaseInOut)
            ) + fadeOut(tween(300))
        }
    ) {
        // 仅在展开/收起过渡动画期间或用户下拉拖动时显现顶部物理圆角（下端始终保持直角填满）；
        // 当抽屉完全展开且过渡动画结束后取消裁剪，完全填满圆角区域。
        val isTransitionSettledVisible =
            transition.currentState == EnterExitState.Visible &&
                transition.targetState == EnterExitState.Visible
        val topOnlyRoundedShape = remember(topCornerRadius) {
            RoundedCornerShape(
                topStart = topCornerRadius,
                topEnd = topCornerRadius,
                bottomStart = 0.dp,
                bottomEnd = 0.dp
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { drawerState.onUpdateContainerHeight(it.height.toFloat()) }
                .graphicsLayer {
                    val offset = drawerState.pullOffsetPx.value
                    translationY = offset
                    if (shouldShowDrawerTopCorners(isTransitionSettledVisible, offset)) {
                        shape = topOnlyRoundedShape
                        clip = true
                    } else {
                        clip = false
                    }
                }
                .predictiveBackForeground(state = drawerState.backState, pullDownDp = 64f)
                .testTag(sheetTestTag)
        ) {
            content()
        }
    }
}

@Composable
fun DrawerPullHandle(
    hintText: String,
    contentDesc: String,
    handleTestTag: String,
    palette: PlayerExpressivePalette,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(handleTestTag)
            .semantics { contentDescription = contentDesc }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(palette.secondaryTextColor.copy(alpha = 0.5f))
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = hintText,
                fontSize = 12.sp,
                color = palette.secondaryTextColor,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

internal data class QueueDisplayEntry(
    val originalIndex: Int,
    val displayPosition: Int,
    val media: PlayableMedia
)

/**
 * 计算播放队列实际要展示的曲目条目列表：
 * - 非随机模式 / 无限推荐模式 / 用户选择「原始顺序」时，按原始播放列表顺序展示；
 * - 随机播放模式下且用户选择「实际顺序」时，严格按 ExoPlayer 的实际随机播放顺序展示。
 */
internal fun buildDisplayedQueueEntries(
    playlist: List<PlayableMedia>,
    shuffleEnabled: Boolean,
    isInfiniteMode: Boolean,
    useActualShuffleOrder: Boolean,
    shuffledOrderIndices: List<Int>
): List<QueueDisplayEntry> {
    if (playlist.isEmpty()) return emptyList()
    val shouldUseActualOrder = shuffleEnabled &&
        !isInfiniteMode &&
        useActualShuffleOrder &&
        shuffledOrderIndices.size == playlist.size &&
        shuffledOrderIndices.all { it in playlist.indices }
    return if (shouldUseActualOrder) {
        shuffledOrderIndices.mapIndexed { displayPos, origIdx ->
            QueueDisplayEntry(
                originalIndex = origIdx,
                displayPosition = displayPos,
                media = playlist[origIdx]
            )
        }
    } else {
        playlist.mapIndexed { idx, media ->
            QueueDisplayEntry(
                originalIndex = idx,
                displayPosition = idx,
                media = media
            )
        }
    }
}

@Composable
fun SaltPlayQueueView(
    playerState: PlayerState,
    playerController: PlayerController,
    displayedTrack: PlayableMedia?,
    palette: PlayerExpressivePalette,
    blurCoverBg: Boolean,
    pullHintText: String = "下滑此处返回播放界面",
    pullHandleTestTag: String = "play_queue_pull_handle",
    currentPullOffsetPx: () -> Float = { 0f },
    onPullDelta: (Float) -> Unit = {},
    onPullSettle: (Float) -> Unit = {},
    onDismiss: () -> Unit
) {
    val currentTrack = displayedTrack
    val isPlaying by playerState.isPlaying.collectAsState()
    val playlist by playerState.playlist.collectAsState()
    val currentIndex by playerState.currentIndex.collectAsState()
    val repeatMode by playerState.repeatMode.collectAsState()
    val shuffleEnabled by playerState.shuffleEnabled.collectAsState()
    val shuffledOrderIndices by playerState.shuffledOrderIndices.collectAsState()
    val infinitePlayMode by playerState.infinitePlayMode.collectAsState()
    val isFetchingRecommendations by playerState.isFetchingRecommendations.collectAsState()
    val useOriginalOrderInShuffle by ThemePrefs.shuffleQueueUseOriginalOrderFlow.collectAsState()
    val showActualOrderInShuffle = !useOriginalOrderInShuffle

    val displayedEntries = remember(
        playlist,
        shuffleEnabled,
        infinitePlayMode.isActive,
        showActualOrderInShuffle,
        shuffledOrderIndices
    ) {
        buildDisplayedQueueEntries(
            playlist = playlist,
            shuffleEnabled = shuffleEnabled,
            isInfiniteMode = infinitePlayMode.isActive,
            useActualShuffleOrder = showActualOrderInShuffle,
            shuffledOrderIndices = shuffledOrderIndices
        )
    }
    val currentDisplayIndex = remember(displayedEntries, currentIndex) {
        displayedEntries.indexOfFirst { it.originalIndex == currentIndex }
    }
    val isShowingActualShuffleOrder = shuffleEnabled && !infinitePlayMode.isActive && showActualOrderInShuffle

    // 按队列展示模式与实际随机序重置 LazyListState 初始位置，彻底消除切换顺序时的锚点回拉与列表抽搐
    val queueLayoutKey = remember(
        displayedEntries.isEmpty(),
        shuffleEnabled,
        isShowingActualShuffleOrder,
        if (isShowingActualShuffleOrder) shuffledOrderIndices else emptyList()
    ) {
        listOf(
            displayedEntries.isEmpty(),
            shuffleEnabled,
            isShowingActualShuffleOrder,
            if (isShowingActualShuffleOrder) shuffledOrderIndices else emptyList<Int>()
        )
    }
    val listState = remember(queueLayoutKey) {
        val initialIdx = if (currentDisplayIndex in displayedEntries.indices) {
            (currentDisplayIndex - 2).coerceAtLeast(0)
        } else {
            0
        }
        LazyListState(firstVisibleItemIndex = initialIdx)
    }
    val coroutineScope = rememberCoroutineScope()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val coverUrl = currentTrack?.coverUrl
    val headerDraggableState = rememberDraggableState { deltaY ->
        onPullDelta(deltaY)
    }
    val queueNestedScrollConnection = rememberDrawerNestedScrollConnection(
        currentPullOffsetPx = currentPullOffsetPx,
        onPullDelta = onPullDelta,
        onPullSettle = onPullSettle
    )

    val isInfinite = infinitePlayMode.isActive
    val modeDesc = when {
        isInfinite -> "无限模式"
        shuffleEnabled -> "随机播放"
        repeatMode == RepeatMode.ONE -> "单曲循环"
        else -> "顺序播放"
    }

    Box(modifier = Modifier.fillMaxSize().background(palette.effectiveBackgroundColor)) {
        PlayerBackgroundLayer(
            coverUrl = coverUrl,
            blurCoverBg = blurCoverBg,
            palette = palette
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 20.dp)
        ) {
            // ── 顶部可下拉收起区域（提示条 + 迷你卡片 + 队列 Header）───────────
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
                    hintText = pullHintText,
                    contentDesc = pullHintText,
                    handleTestTag = pullHandleTestTag,
                    palette = palette,
                    onDismiss = onDismiss
                )

                Spacer(Modifier.height(8.dp))

                // ── 顶部当前播放 Mini 卡片（播放模式图标按钮置于播放按钮左侧）─────────
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = palette.cardSurfaceColor.copy(alpha = 0.90f),
                    modifier = Modifier.fillMaxWidth()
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
                                    painter = painterResource(id = R.drawable.ic_ame_status),
                                    contentDescription = null,
                                    tint = palette.onSecondaryButton,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }

                        Spacer(Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = currentTrack?.title ?: "未在播放",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.primaryTextColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = buildString {
                                    append(currentTrack?.artist ?: "未知歌手")
                                    if (!currentTrack?.album.isNullOrBlank()) append(" - ${currentTrack?.album}")
                                },
                                fontSize = 12.sp,
                                color = palette.secondaryTextColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    if (!isInfinite) {
                                        if (shuffleEnabled) {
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
                                    }
                                },
                                modifier = Modifier
                                    .size(40.dp)
                                    .testTag("btn_queue_play_mode")
                            ) {
                                if (isInfinite) {
                                    Text(
                                        text = "∞",
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.primaryTextColor,
                                        modifier = Modifier.semantics {
                                            contentDescription = "无限模式"
                                        }
                                    )
                                } else {
                                    val modeIcon = when {
                                        shuffleEnabled -> Icons.Rounded.Shuffle
                                        repeatMode == RepeatMode.ONE -> Icons.Rounded.RepeatOne
                                        else -> Icons.AutoMirrored.Rounded.ArrowForward
                                    }
                                    Icon(
                                        imageVector = modeIcon,
                                        contentDescription = modeDesc,
                                        tint = palette.primaryTextColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            IconButton(
                                onClick = { playerController.togglePlayPause() },
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(
                                    if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = "播放/暂停",
                                    tint = palette.playedLyricColor,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                            IconButton(
                                onClick = { playerController.skipToNext() },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.SkipNext,
                                    contentDescription = "下一首",
                                    tint = palette.primaryTextColor,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // ── 队列 Header 栏 ─────────────────────────────────────────────
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val counterPos = when {
                        displayedEntries.isEmpty() -> 0
                        currentDisplayIndex >= 0 -> currentDisplayIndex + 1
                        else -> (currentIndex + 1).coerceIn(1, displayedEntries.size)
                    }
                    Text(
                        text = "$counterPos / ${displayedEntries.size}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.secondaryTextColor,
                        modifier = Modifier.testTag("play_queue_counter")
                    )

                    Spacer(Modifier.weight(1f))

                    Text(
                        text = if (infinitePlayMode.isActive) "∞ ${infinitePlayMode.label}" else "播放队列",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.primaryTextColor,
                        letterSpacing = 0.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 200.dp)
                    )

                    if (isFetchingRecommendations) {
                        Spacer(Modifier.width(6.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.5.dp,
                            color = palette.playedLyricColor
                        )
                    }

                    Spacer(Modifier.weight(1f))

                    if (infinitePlayMode.isActive) {
                        TextButtonPill(
                            text = "退出漫游",
                            color = palette.playedLyricColor,
                            onClick = { playerController.disableInfinitePlayback() }
                        )
                    } else if (displayedEntries.isNotEmpty() && currentDisplayIndex >= 0) {
                        Surface(
                            onClick = {
                                coroutineScope.launch {
                                    listState.animateScrollToItem((currentDisplayIndex - 2).coerceAtLeast(0))
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = palette.cardSurfaceColor.copy(alpha = 0.72f),
                            modifier = Modifier.testTag("btn_queue_locate_current")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MyLocation,
                                    contentDescription = "定位当前播放",
                                    tint = palette.playedLyricColor,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "定位",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.primaryTextColor
                                )
                            }
                        }
                    } else {
                        Spacer(Modifier.width(44.dp))
                    }
                }

                Spacer(Modifier.height(8.dp))
            }

            // ── 队列曲目列表（向下填满屏幕空间并自然延伸至导航栏区域）─────────────────
            if (displayedEntries.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(bottom = navBarBottom)
                        .draggable(
                            orientation = Orientation.Vertical,
                            state = headerDraggableState,
                            onDragStopped = { velocity -> onPullSettle(velocity) }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (isFetchingRecommendations) "正在加载推荐曲目..." else "播放队列为空",
                        fontSize = 14.sp,
                        color = palette.secondaryTextColor
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .nestedScroll(queueNestedScrollConnection),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = navBarBottom + 16.dp)
                ) {
                    items(
                        items = displayedEntries,
                        key = { entry -> "${entry.originalIndex}_${entry.media.id}" }
                    ) { entry ->
                        val isSelected = entry.originalIndex == currentIndex
                        val isNextUp = !isSelected &&
                            repeatMode != RepeatMode.ONE &&
                            (!shuffleEnabled || isShowingActualShuffleOrder) &&
                            currentDisplayIndex >= 0 &&
                            entry.displayPosition == currentDisplayIndex + 1
                        SaltQueueTrackRow(
                            media = entry.media,
                            isSelected = isSelected,
                            palette = palette,
                            displayNumber = entry.displayPosition + 1,
                            isNextUp = isNextUp,
                            modifier = Modifier.testTag("play_queue_item_${entry.media.id}"),
                            onClick = {
                                if (shuffleEnabled &&
                                    !infinitePlayMode.isActive &&
                                    useOriginalOrderInShuffle &&
                                    entry.originalIndex != currentIndex
                                ) {
                                    playerController.skipToIndexAndReshuffle(entry.originalIndex)
                                } else {
                                    playerController.skipToIndex(entry.originalIndex)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TextButtonPill(
    text: String,
    color: Color,
    onClick: () -> Unit
) {
    androidx.compose.material3.TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

@Composable
fun SaltQueueTrackRow(
    media: PlayableMedia,
    isSelected: Boolean,
    palette: PlayerExpressivePalette,
    displayNumber: Int? = null,
    isNextUp: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (isSelected) {
            blend(palette.cardSurfaceColor, palette.primaryButtonContainer, 0.28f).copy(alpha = 0.92f)
        } else {
            palette.cardSurfaceColor.copy(alpha = 0.65f)
        },
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (displayNumber != null || isSelected) {
                Box(
                    modifier = Modifier.width(28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(
                            Icons.Rounded.Equalizer,
                            contentDescription = "正在播放",
                            tint = palette.playedLyricColor,
                            modifier = Modifier.size(18.dp)
                        )
                    } else if (displayNumber != null) {
                        Text(
                            text = displayNumber.toString(),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.secondaryTextColor.copy(alpha = 0.85f),
                            textAlign = TextAlign.Center,
                            maxLines = 1
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = media.title,
                    fontSize = 15.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = if (isSelected) palette.playedLyricColor else palette.primaryTextColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = buildString {
                        append(media.artist)
                        if (media.album.isNotBlank()) append(" - ${media.album}")
                    },
                    fontSize = 12.sp,
                    color = palette.secondaryTextColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isNextUp) {
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = palette.secondaryButtonContainer.copy(alpha = 0.85f),
                    modifier = Modifier.testTag("play_queue_next_up_badge")
                ) {
                    Text(
                        text = "下一首",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.onSecondaryButton,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaltLandscapePlayQueueSheet(
    playerState: PlayerState,
    playerController: PlayerController,
    palette: PlayerExpressivePalette,
    onDismiss: () -> Unit
) {
    val configuration = LocalConfiguration.current
    val topCornerRadius = rememberScreenTopCornerRadius()
    val playlist by playerState.playlist.collectAsState()
    val currentIndex by playerState.currentIndex.collectAsState()
    val repeatMode by playerState.repeatMode.collectAsState()
    val shuffleEnabled by playerState.shuffleEnabled.collectAsState()
    val shuffledOrderIndices by playerState.shuffledOrderIndices.collectAsState()
    val infinitePlayMode by playerState.infinitePlayMode.collectAsState()
    val isFetchingRecommendations by playerState.isFetchingRecommendations.collectAsState()
    val useOriginalOrderInShuffle by ThemePrefs.shuffleQueueUseOriginalOrderFlow.collectAsState()
    val showActualOrderInShuffle = !useOriginalOrderInShuffle

    val displayedEntries = remember(
        playlist,
        shuffleEnabled,
        infinitePlayMode.isActive,
        showActualOrderInShuffle,
        shuffledOrderIndices
    ) {
        buildDisplayedQueueEntries(
            playlist = playlist,
            shuffleEnabled = shuffleEnabled,
            isInfiniteMode = infinitePlayMode.isActive,
            useActualShuffleOrder = showActualOrderInShuffle,
            shuffledOrderIndices = shuffledOrderIndices
        )
    }
    val currentDisplayIndex = remember(displayedEntries, currentIndex) {
        displayedEntries.indexOfFirst { it.originalIndex == currentIndex }
    }
    val isShowingActualShuffleOrder = shuffleEnabled && !infinitePlayMode.isActive && showActualOrderInShuffle
    val queueLayoutKey = remember(
        displayedEntries.isEmpty(),
        shuffleEnabled,
        isShowingActualShuffleOrder,
        if (isShowingActualShuffleOrder) shuffledOrderIndices else emptyList()
    ) {
        listOf(
            displayedEntries.isEmpty(),
            shuffleEnabled,
            isShowingActualShuffleOrder,
            if (isShowingActualShuffleOrder) shuffledOrderIndices else emptyList<Int>()
        )
    }
    val listState = remember(queueLayoutKey) {
        val initialIdx = if (currentDisplayIndex in displayedEntries.indices) {
            (currentDisplayIndex - 2).coerceAtLeast(0)
        } else {
            0
        }
        LazyListState(firstVisibleItemIndex = initialIdx)
    }
    val coroutineScope = rememberCoroutineScope()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = topCornerRadius, topEnd = topCornerRadius),
        containerColor = palette.cardSurfaceColor,
        contentColor = palette.primaryTextColor,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        Akari.NCM.player.ui.theme.EdgeToEdgeDialogWindowEffect(
            isLightStatusBars = palette.isLightBackground,
            isLightNavigationBars = palette.isLightBackground
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = configuration.screenHeightDp.dp * 0.85f)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
        ) {
            val counterPos = when {
                displayedEntries.isEmpty() -> 0
                currentDisplayIndex >= 0 -> currentDisplayIndex + 1
                else -> (currentIndex + 1).coerceIn(1, displayedEntries.size)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "播放队列 ($counterPos / ${displayedEntries.size})",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.primaryTextColor
                )
                if (infinitePlayMode.isActive) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = palette.secondaryButtonContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "∞ ${infinitePlayMode.label}",
                                fontSize = 12.sp,
                                color = palette.onSecondaryButton,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (isFetchingRecommendations) {
                                Spacer(Modifier.width(6.dp))
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    strokeWidth = 1.5.dp,
                                    color = palette.onSecondaryButton
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "退出无限推荐",
                                tint = palette.onSecondaryButton,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { playerController.disableInfinitePlayback() }
                            )
                        }
                    }
                } else if (displayedEntries.isNotEmpty() && currentDisplayIndex >= 0) {
                    Surface(
                        onClick = {
                            coroutineScope.launch {
                                listState.animateScrollToItem((currentDisplayIndex - 2).coerceAtLeast(0))
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = palette.secondaryButtonContainer.copy(alpha = 0.72f),
                        modifier = Modifier.testTag("btn_queue_locate_current")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MyLocation,
                                contentDescription = "定位当前播放",
                                tint = palette.onSecondaryButton,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "定位",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.onSecondaryButton
                            )
                        }
                    }
                }
            }
            if (displayedEntries.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (isFetchingRecommendations) "正在加载推荐曲目..." else "播放队列为空",
                        color = palette.secondaryTextColor
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    items(
                        items = displayedEntries,
                        key = { entry -> "${entry.originalIndex}_${entry.media.id}" }
                    ) { entry ->
                        val isSelected = entry.originalIndex == currentIndex
                        val isNextUp = !isSelected &&
                            repeatMode != RepeatMode.ONE &&
                            (!shuffleEnabled || isShowingActualShuffleOrder) &&
                            currentDisplayIndex >= 0 &&
                            entry.displayPosition == currentDisplayIndex + 1
                        SaltQueueTrackRow(
                            media = entry.media,
                            isSelected = isSelected,
                            palette = palette,
                            displayNumber = entry.displayPosition + 1,
                            isNextUp = isNextUp,
                            modifier = Modifier.testTag("play_queue_item_${entry.media.id}"),
                            onClick = {
                                if (shuffleEnabled &&
                                    !infinitePlayMode.isActive &&
                                    useOriginalOrderInShuffle &&
                                    entry.originalIndex != currentIndex
                                ) {
                                    playerController.skipToIndexAndReshuffle(entry.originalIndex)
                                } else {
                                    playerController.skipToIndex(entry.originalIndex)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
