package Akari.NCM.player.ui.screen

import Akari.NCM.player.BuildConfig
import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.LogLevel
import Akari.NCM.player.core.QualityLevel
import Akari.NCM.player.core.UserProfile
import Akari.NCM.player.core.VipTier
import Akari.NCM.player.data.AppPackageVariant
import Akari.NCM.player.data.AppUpdateManager
import Akari.NCM.player.data.ColorVariant
import Akari.NCM.player.data.ContrastLevel
import Akari.NCM.player.data.CustomFontManager
import Akari.NCM.player.data.FontItemInfo
import Akari.NCM.player.data.FontSource
import Akari.NCM.player.data.LoudnessOffsetMode
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.data.UpdateChannel
import Akari.NCM.player.data.UpdateCheckResult
import Akari.NCM.player.core.MvResolution
import Akari.NCM.player.data.DynamicBgFillMode
import Akari.NCM.player.data.DynamicBgSourcePriority
import Akari.NCM.player.data.PlayerBackgroundMode
import Akari.NCM.player.data.UserSessionManager
import Akari.NCM.player.data.VideoCacheManager
import Akari.NCM.player.player.floating.FloatingLyricController
import Akari.NCM.player.ui.component.FloatingLyricSettingsSheet
import Akari.NCM.player.ui.component.AdaptiveButtonGroup
import Akari.NCM.player.ui.component.AdaptiveButtonSpec
import Akari.NCM.player.ui.component.AmeAdaptiveGroupCard
import Akari.NCM.player.ui.component.AmeGlasmioBackdropContainer
import Akari.NCM.player.ui.component.AmeGlasmioIconButton
import Akari.NCM.player.ui.component.AmeSlider
import Akari.NCM.player.ui.component.AmeSwitch
import Akari.NCM.player.ui.component.ExpressiveButtonStyle
import Akari.NCM.player.ui.component.PredictiveBackEasing
import Akari.NCM.player.ui.component.UpdateResultDialog
import Akari.NCM.player.ui.component.predictiveBackBackground
import Akari.NCM.player.ui.component.predictiveBackForeground
import Akari.NCM.player.ui.component.rememberPredictiveBackState
import Akari.NCM.player.ui.theme.LocalGlasmioEnabled
import Akari.NCM.player.ui.theme.supportsGlasmioPlatform
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.util.UnstableApi
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 设置一级菜单类别定义；调试功能固定位于最底部。
 */
enum class SettingsCategory(
    val title: String,
    val testTag: String
) {
    ACCOUNT("账号", "settings_category_account"),
    PLAYBACK("播放", "settings_category_playback"),
    APPEARANCE("外观与主题", "settings_category_appearance"),
    LOCAL_MUSIC("本地音乐", "settings_category_local_music"),
    DOWNLOAD("下载与离线", "settings_category_download"),
    LIVE_ISLAND("灵动岛与实时控制", "settings_category_live_island"),
    UPDATE("软件更新", "settings_category_update"),
    DEBUG("调试功能", "settings_category_debug")
}

@UnstableApi
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SettingsScreen(
    sessionManager: UserSessionManager,
    ncmApi: NcmApi,
    localFolderManager: Akari.NCM.player.data.LocalFolderManager,
    audioDownloadManager: Akari.NCM.player.data.AudioDownloadManager? = null,
    onOpenLog: () -> Unit = {},
    onOpenWebLogin: (() -> Unit)? = null,
    floatingLyricController: FloatingLyricController? = null,
    videoCacheManager: VideoCacheManager? = null,
    initialCategory: SettingsCategory? = null,
    backHandlerEnabled: Boolean = true,
    eqState: Akari.NCM.player.core.eq.EqState = Akari.NCM.player.core.eq.EqState(),
    eqCallbacks: Akari.NCM.player.ui.component.ParametricEqCallbacks = Akari.NCM.player.ui.component.ParametricEqCallbacks(),
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val apiBaseUrl by sessionManager.apiBaseUrlState.collectAsState()
    val userProfile by sessionManager.userProfileState.collectAsState()
    val cookie by sessionManager.cookieState.collectAsState()
    val isLoggedIn = remember(cookie) { sessionManager.isLoggedIn() }
    val homepageMode by sessionManager.homepageModeState.collectAsState()
    val hasApi = apiBaseUrl.isNotBlank()

    val scope = rememberCoroutineScope()
    var isRefreshingProfile by remember { mutableStateOf(false) }

    var folderDirsList by remember { mutableStateOf(localFolderManager.getDirectories().toList()) }
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }.onFailure {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
            scope.launch {
                localFolderManager.addDirectory(uri.toString())
                folderDirsList = localFolderManager.getDirectories().toList()
                Toast.makeText(context, "已添加文件夹，正在扫描...", Toast.LENGTH_SHORT).show()
                localFolderManager.scanAllFolders()
                Toast.makeText(context, "扫描完成", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val downloadFolderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            sessionManager.saveDownloadPath(uri.toString())
            Toast.makeText(
                context,
                "已设置下载路径: ${UserSessionManager.formatDownloadPathForDisplay(uri.toString())}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    var showWebLoginDialog by remember { mutableStateOf(false) }
    val openWebLogin: () -> Unit = {
        if (onOpenWebLogin != null) {
            onOpenWebLogin()
        } else {
            showWebLoginDialog = true
        }
    }
    var showCustomAccentDialog by remember { mutableStateOf(false) }
    var showThemeModeDialog by remember { mutableStateOf(false) }
    var showExpressiveStyleDialog by remember { mutableStateOf(false) }
    var showProfileDetailDialog by remember { mutableStateOf(false) }
    var showHomepageModeDialog by remember { mutableStateOf(false) }
    var showFoldersDialog by remember { mutableStateOf(false) }
    var showLogLevelDialog by remember { mutableStateOf(false) }
    var showLogSizeDialog by remember { mutableStateOf(false) }
    var showLoudnessDialog by remember { mutableStateOf(false) }
    var showParametricEqSheet by remember { mutableStateOf(false) }
    var showQualityDialog by remember { mutableStateOf(false) }
    var showWifiQualityDialog by remember { mutableStateOf(false) }
    var showCellularQualityDialog by remember { mutableStateOf(false) }
    var showSpecialFallbackDialog by remember { mutableStateOf(false) }
    var showDownloadQualityDialog by remember { mutableStateOf(false) }
    var showDownloadPathDialog by remember { mutableStateOf(false) }
    var showDownloadedTracksDialog by remember { mutableStateOf(false) }
    var showFontDialog by remember { mutableStateOf(false) }

    val selectedQuality by sessionManager.qualityState.collectAsState()
    val networkQualityIsolation by sessionManager.networkQualityIsolationState.collectAsState()
    val selectedWifiQuality by sessionManager.wifiQualityState.collectAsState()
    val selectedCellularQuality by sessionManager.cellularQualityState.collectAsState()
    val specialQualityFallback by sessionManager.specialQualityFallbackState.collectAsState()
    val selectedDownloadQuality by sessionManager.downloadQualityState.collectAsState()
    val autoDownloadOnFavorite by sessionManager.autoDownloadOnFavoriteState.collectAsState()
    val autoDownloadWifiOnly by sessionManager.autoDownloadWifiOnlyState.collectAsState()
    val downloadPath by sessionManager.downloadPathState.collectAsState()
    val userVipTier = if (isLoggedIn) (userProfile?.vipTier ?: VipTier.NONE) else VipTier.NONE
    val effectiveQuality = remember(selectedQuality, networkQualityIsolation, selectedWifiQuality, selectedCellularQuality, userProfile, isLoggedIn) {
        sessionManager.getEffectiveQualityLevel()
    }
    val effectiveWifiQuality = remember(selectedWifiQuality, selectedQuality, userProfile, isLoggedIn) {
        sessionManager.getEffectiveWifiQualityLevel()
    }
    val effectiveCellularQuality = remember(selectedCellularQuality, userProfile, isLoggedIn) {
        sessionManager.getEffectiveCellularQualityLevel()
    }
    val effectiveDownloadQuality = remember(selectedDownloadQuality, userProfile, isLoggedIn) {
        sessionManager.getEffectiveDownloadQualityLevel()
    }

    LaunchedEffect(Unit) {
        CustomFontManager.init(context)
    }
    LaunchedEffect(isLoggedIn) {
        if (isLoggedIn) {
            runCatching { ncmApi.getUserProfile() }
        }
    }
    val selectedFontInfo by CustomFontManager.selectedFontInfoFlow.collectAsState()
    val selectedFontId by CustomFontManager.selectedFontIdFlow.collectAsState()
    val importedFonts by CustomFontManager.importedFontsFlow.collectAsState()

    val updateChannel by ThemePrefs.updateChannelFlow.collectAsState()
    val autoCheckUpdate by ThemePrefs.autoCheckUpdateFlow.collectAsState()
    var showUpdateChannelDialog by remember { mutableStateOf(false) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var updateResult by remember { mutableStateOf<UpdateCheckResult?>(null) }
    var showUpdateResultDialog by remember { mutableStateOf(false) }

    val volumeNormalizationEnabled by ThemePrefs.volumeNormalizationFlow.collectAsState()
    val targetLoudnessLufs by ThemePrefs.targetLoudnessFlow.collectAsState()
    val loudnessPeakLimitEnabled by ThemePrefs.loudnessPeakLimitFlow.collectAsState()
    val loudnessNegativeGainOnly by ThemePrefs.loudnessNegativeGainOnlyFlow.collectAsState()
    val loudnessOffsetMode by ThemePrefs.loudnessOffsetModeFlow.collectAsState()
    val loudnessOffsetPercent by ThemePrefs.loudnessOffsetPercentFlow.collectAsState()
    val loudnessOffsetTenthsDb by ThemePrefs.loudnessOffsetTenthsDbFlow.collectAsState()
    val loudnessPrefetchCount by ThemePrefs.loudnessPrefetchCountFlow.collectAsState()
    val playbackFadeEnabled by ThemePrefs.playbackFadeEnabledFlow.collectAsState()
    val keepPlayingOnTaskRemoved by ThemePrefs.keepPlayingOnTaskRemovedFlow.collectAsState()
    val shuffleQueueUseOriginalOrder by ThemePrefs.shuffleQueueUseOriginalOrderFlow.collectAsState()
    val neteaseScrobbleEnabled by ThemePrefs.neteaseScrobbleEnabledFlow.collectAsState()

    val isMonet by ThemePrefs.monetFlow.collectAsState()
    val colorVariant by ThemePrefs.colorVariantFlow.collectAsState()
    val contrastLevel by ThemePrefs.contrastLevelFlow.collectAsState()
    val useMaterialBg by ThemePrefs.useMaterialBgFlow.collectAsState()
    val glasmioEnabled by ThemePrefs.glasmioEnabledFlow.collectAsState()
    val supportsGlasmio = remember { supportsGlasmioPlatform() }
    val isGlasmioActive = LocalGlasmioEnabled.current && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val playerBlurCoverBg by ThemePrefs.playerBlurCoverBgFlow.collectAsState()
    val playerBackgroundMode by ThemePrefs.playerBackgroundModeFlow.collectAsState()
    val dynamicBgFillMode by ThemePrefs.dynamicBgFillModeFlow.collectAsState()
    val dynamicBgSourcePriority by ThemePrefs.dynamicBgSourcePriorityFlow.collectAsState()
    val dynamicBgAllowCellular by ThemePrefs.dynamicBgAllowCellularFlow.collectAsState()
    val mvNetworkIsolation by sessionManager.mvNetworkResolutionIsolationState.collectAsState()
    val mvResolution by sessionManager.mvResolutionState.collectAsState()
    val mvWifiResolution by sessionManager.mvWifiResolutionState.collectAsState()
    val mvCellularResolution by sessionManager.mvCellularResolutionState.collectAsState()
    val bgVideoResSeparated by sessionManager.bgVideoResolutionSeparatedState.collectAsState()
    val bgVideoResolution by sessionManager.bgVideoResolutionState.collectAsState()
    val bgVideoWifiResolution by sessionManager.bgVideoWifiResolutionState.collectAsState()
    val bgVideoCellularResolution by sessionManager.bgVideoCellularResolutionState.collectAsState()
    val mvAutoResumeMusic by sessionManager.mvAutoResumeMusicOnExitState.collectAsState()
    val floatingLyricEnabled by ThemePrefs.floatingLyricEnabledFlow.collectAsState()
    val floatingLyricLocked by ThemePrefs.floatingLyricLockedFlow.collectAsState()
    var showMvResPickerMode by remember { mutableStateOf<String?>(null) }
    var showBgModeDialog by remember { mutableStateOf(false) }
    var showBgFillDialog by remember { mutableStateOf(false) }
    var showBgSourceDialog by remember { mutableStateOf(false) }
    var showFloatingLyricSheet by remember { mutableStateOf(false) }
    var videoCacheBytes by remember { mutableStateOf(videoCacheManager?.getCacheSizeBytes() ?: 0L) }
    val accentColorLong by ThemePrefs.accentColorFlow.collectAsState()

    val currentLogLevel by AppLogger.currentLevel.collectAsState()
    val maxFileSizeKb by AppLogger.maxFileSizeKb.collectAsState()
    val showMatchStatus by ThemePrefs.showMatchStatusFlow.collectAsState()
    val liveIslandEnabled by ThemePrefs.liveIslandEnabledFlow.collectAsState()
    val islandManager = remember { Akari.NCM.player.player.island.IslandLiveNotificationManager(context) }
    var canPostPromoted by remember { mutableStateOf(islandManager.canPostLiveUpdates()) }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                canPostPromoted = islandManager.canPostLiveUpdates()
                videoCacheBytes = videoCacheManager?.getCacheSizeBytes() ?: 0L
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(context, "需要开启通知权限以展示灵动岛与实况歌词", Toast.LENGTH_SHORT).show()
        }
    }

    val themeMode by ThemePrefs.themeFlow.collectAsState()
    val themeModeDesc = when (themeMode) {
        ThemePrefs.THEME_LIGHT -> "浅色模式"
        ThemePrefs.THEME_DARK -> "深色模式"
        else -> "跟随系统"
    }
    val modeDesc = when (homepageMode) {
        Akari.NCM.player.core.HomepageMode.APP_LIKE -> "类官方 APP 首页体验"
        Akari.NCM.player.core.HomepageMode.DAILY_ONLY -> "仅获取每日推荐歌单"
        Akari.NCM.player.core.HomepageMode.HIGH_QUALITY_ONLY -> "仅获取精品歌单 / 网友精选碟"
    }
    val currentPkgVariant = remember { AppPackageVariant.fromContext(context) }
    val currentVersion = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: BuildConfig.VERSION_NAME
    }

    var selectedCategory by remember(initialCategory) { mutableStateOf(initialCategory) }
    var lastNonNullCategory by remember(initialCategory) { mutableStateOf(initialCategory) }
    LaunchedEffect(selectedCategory) {
        if (selectedCategory != null) {
            lastNonNullCategory = selectedCategory
        }
    }

    val subPageBackState = rememberPredictiveBackState(
        enabled = backHandlerEnabled && selectedCategory != null,
        resetKey = selectedCategory
    ) {
        selectedCategory = null
    }

    val categoryListState = rememberLazyListState()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // ── 一级菜单：设置类别列表（在二级页面预见性返回时作为底层透出） ──
        if (selectedCategory == null || subPageBackState.isVisibleInBackground) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (selectedCategory != null && subPageBackState.isVisibleInBackground) {
                            Modifier.predictiveBackBackground(
                                progress = subPageBackState.progress,
                                swipeEdge = subPageBackState.swipeEdge
                            )
                        } else {
                            Modifier
                        }
                    )
            ) {
                AmeGlasmioBackdropContainer(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                    sampledContent = {
                        LazyColumn(
                            state = categoryListState,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background)
                                .wrapContentWidth(Alignment.CenterHorizontally)
                                .widthIn(max = 840.dp)
                                .testTag("settings_category_list"),
                            contentPadding = PaddingValues(
                                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 68.dp,
                                bottom = navBarBottom + 32.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                        // ── 核心设置组：账号、播放、外观与主题 ──
                        item(key = "group_core") {
                            SettingsGroupCard {
                                if (hasApi) {
                                    val accountSubtitle = if (isLoggedIn) {
                                        val nick = userProfile?.nickname?.takeIf { it.isNotBlank() } ?: "已登录网易云用户"
                                        val vipSuffix = if (userVipTier != VipTier.NONE) " (${userVipTier.badgeText})" else ""
                                        "$nick$vipSuffix · $modeDesc"
                                    } else {
                                        "未登录网易云账号 · 登录与首页展示模式"
                                    }
                                    SettingsCategoryRow(
                                        category = SettingsCategory.ACCOUNT,
                                        icon = Icons.Rounded.AccountCircle,
                                        avatarUrl = if (isLoggedIn) userProfile?.avatarUrl else null,
                                        avatarFallbackChar = if (isLoggedIn) (userProfile?.nickname?.firstOrNull() ?: 'U') else null,
                                        onClick = { selectedCategory = SettingsCategory.ACCOUNT }
                                    )
                                    SettingsInnerDivider()
                                }

                                val playbackQualitySummary = if (networkQualityIsolation) {
                                    "Wi-Fi ${effectiveWifiQuality.label} / 数据 ${effectiveCellularQuality.label}"
                                } else {
                                    effectiveQuality.label
                                }
                                SettingsCategoryRow(
                                    category = SettingsCategory.PLAYBACK,
                                    icon = Icons.Rounded.PlayCircle,
                                    onClick = { selectedCategory = SettingsCategory.PLAYBACK }
                                )

                                SettingsInnerDivider()

                                SettingsCategoryRow(
                                    category = SettingsCategory.APPEARANCE,
                                    icon = Icons.Rounded.Palette,
                                    onClick = { selectedCategory = SettingsCategory.APPEARANCE }
                                )
                            }
                        }

                        // ── 曲库与系统联动组：本地音乐、下载与离线、灵动岛与实时控制 ──
                        item(key = "group_media_system") {
                            SettingsGroupCard {
                                SettingsCategoryRow(
                                    category = SettingsCategory.LOCAL_MUSIC,
                                    icon = Icons.Rounded.FolderOpen,
                                    onClick = { selectedCategory = SettingsCategory.LOCAL_MUSIC }
                                )

                                SettingsInnerDivider()

                                SettingsCategoryRow(
                                    category = SettingsCategory.DOWNLOAD,
                                    icon = Icons.Rounded.Download,
                                    onClick = { selectedCategory = SettingsCategory.DOWNLOAD }
                                )

                                SettingsInnerDivider()

                                SettingsCategoryRow(
                                    category = SettingsCategory.LIVE_ISLAND,
                                    icon = Icons.Rounded.NotificationsActive,
                                    onClick = { selectedCategory = SettingsCategory.LIVE_ISLAND }
                                )
                            }
                        }

                        // ── 应用与更新组 ──
                        item(key = "group_update") {
                            SettingsGroupCard {
                                SettingsCategoryRow(
                                    category = SettingsCategory.UPDATE,
                                    subtitle = currentVersion,
                                    icon = Icons.Rounded.SystemUpdate,
                                    onClick = { selectedCategory = SettingsCategory.UPDATE }
                                )
                            }
                        }

                        // ── 调试功能（固定位于最底部） ──
                        item(key = "group_debug") {
                            SettingsGroupCard {
                                SettingsCategoryRow(
                                    category = SettingsCategory.DEBUG,
                                    icon = Icons.Rounded.BugReport,
                                    iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    onClick = { selectedCategory = SettingsCategory.DEBUG }
                                )
                            }
                        }
                        }
                    },
                    overlayContent = {
                        SettingsHeaderBar(
                            title = "设置",
                            isGlasmioActive = isGlasmioActive,
                            onBack = onBack
                        )
                    }
                )

                if (selectedCategory != null && subPageBackState.isVisibleInBackground) {
                    val scrimAlpha = 0.35f * (1f - PredictiveBackEasing.transform(subPageBackState.progress.coerceIn(0f, 1f)))
                    if (scrimAlpha > 0.005f) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = scrimAlpha))
                        )
                    }
                }
            }
        }

        // ── 二级菜单：所选设置类别下的详细选项 ──
        AnimatedVisibility(
            visible = selectedCategory != null,
            enter = slideInHorizontally(initialOffsetX = { it }, animationSpec = tween(300)) + fadeIn(tween(240)),
            exit = if (subPageBackState.isDismissedByGesture) {
                ExitTransition.None
            } else {
                slideOutHorizontally(targetOffsetX = { it }, animationSpec = tween(260)) + fadeOut(tween(200))
            },
            modifier = Modifier.fillMaxSize()
        ) {
            val displayCategory = selectedCategory ?: lastNonNullCategory ?: return@AnimatedVisibility
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .predictiveBackForeground(state = subPageBackState, pullDownDp = 12f)
                    .background(MaterialTheme.colorScheme.background)
            ) {
                AmeGlasmioBackdropContainer(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                    sampledContent = {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background)
                                .wrapContentWidth(Alignment.CenterHorizontally)
                                .widthIn(max = 840.dp)
                                .testTag("settings_subpage_${displayCategory.name.lowercase()}"),
                            contentPadding = PaddingValues(
                                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 68.dp,
                                bottom = navBarBottom + 32.dp
                            )
                        ) {
                        when (displayCategory) {
                            SettingsCategory.ACCOUNT -> {
                                if (hasApi) {
                                    item(key = "account_section") {
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            SectionHeader("网易云账号")
                                            SettingsGroupCard {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable {
                                                            if (isLoggedIn) {
                                                                showProfileDetailDialog = true
                                                            } else {
                                                                openWebLogin()
                                                            }
                                                        }
                                                        .padding(horizontal = 18.dp, vertical = 14.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    if (isLoggedIn) {
                                                        if (!userProfile?.avatarUrl.isNullOrBlank()) {
                                                            AsyncImage(
                                                                model = userProfile?.avatarUrl,
                                                                contentDescription = "用户头像",
                                                                modifier = Modifier
                                                                    .size(48.dp)
                                                                    .clip(CircleShape)
                                                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                                                contentScale = ContentScale.Crop
                                                            )
                                                        } else {
                                                            Box(
                                                                modifier = Modifier
                                                                    .size(48.dp)
                                                                    .clip(CircleShape)
                                                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                                                contentAlignment = Alignment.Center
                                                            ) {
                                                                Text(
                                                                    text = (userProfile?.nickname?.firstOrNull() ?: 'U').toString(),
                                                                    style = MaterialTheme.typography.titleMedium,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                                                )
                                                            }
                                                        }
                                                        Spacer(modifier = Modifier.width(14.dp))
                                                        Row(
                                                            modifier = Modifier.weight(1f),
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Text(
                                                                userProfile?.nickname?.takeIf { it.isNotBlank() } ?: "已登录网易云用户",
                                                                style = MaterialTheme.typography.titleMedium,
                                                                fontWeight = FontWeight.Bold,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            if (userVipTier != VipTier.NONE) {
                                                                Spacer(modifier = Modifier.width(8.dp))
                                                                SuggestionChip(
                                                                    onClick = { showProfileDetailDialog = true },
                                                                    label = { Text(userVipTier.badgeText, fontSize = 10.sp, fontWeight = FontWeight.Bold) },
                                                                    modifier = Modifier.height(24.dp)
                                                                )
                                                            }
                                                        }
                                                        IconButton(
                                                            onClick = {
                                                                if (!isRefreshingProfile) {
                                                                    isRefreshingProfile = true
                                                                    scope.launch {
                                                                        val profile = ncmApi.getUserProfile()
                                                                        if (profile != null) {
                                                                            sessionManager.saveUserProfile(profile)
                                                                            Toast.makeText(context, "用户信息已更新", Toast.LENGTH_SHORT).show()
                                                                        } else {
                                                                            Toast.makeText(context, "获取用户信息失败", Toast.LENGTH_SHORT).show()
                                                                        }
                                                                        isRefreshingProfile = false
                                                                    }
                                                                }
                                                            }
                                                        ) {
                                                            if (isRefreshingProfile) {
                                                                CircularProgressIndicator(
                                                                    modifier = Modifier.size(18.dp),
                                                                    strokeWidth = 2.dp,
                                                                    color = MaterialTheme.colorScheme.primary
                                                                )
                                                            } else {
                                                                Icon(
                                                                    Icons.Rounded.Refresh,
                                                                    contentDescription = "重新获取用户信息",
                                                                    tint = MaterialTheme.colorScheme.primary
                                                                )
                                                            }
                                                        }
                                                        Icon(
                                                            Icons.Rounded.ChevronRight,
                                                            contentDescription = "查看个人信息",
                                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    } else {
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                "未登录网易云账号",
                                                                style = MaterialTheme.typography.titleMedium,
                                                                fontWeight = FontWeight.Bold
                                                            )
                                                        }
                                                        Spacer(modifier = Modifier.width(12.dp))
                                                        Button(
                                                            onClick = openWebLogin,
                                                            shape = RoundedCornerShape(20.dp),
                                                            modifier = Modifier.testTag("btn_web_login")
                                                        ) {
                                                            Text("网页登录", fontWeight = FontWeight.Bold)
                                                        }
                                                    }
                                                }

                                                SettingsInnerDivider()

                                                SettingItem(
                                                    title = "首页展示模式",
                                                    subtitle = modeDesc,
                                                    onClick = { showHomepageModeDialog = true }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            SettingsCategory.PLAYBACK -> {
                                item(key = "playback_section") {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        SectionHeader("音频与声音")
                                        SettingsGroupCard {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        sessionManager.setNetworkQualityIsolationEnabled(!networkQualityIsolation)
                                                    }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_network_quality_isolation"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "Wi-Fi / 移动数据音质隔离",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = networkQualityIsolation,
                                                    onCheckedChange = {
                                                        sessionManager.setNetworkQualityIsolationEnabled(it)
                                                    },
                                                    modifier = Modifier.testTag("switch_network_quality_isolation")
                                                )
                                            }

                                            SettingsInnerDivider()

                                            AnimatedContent(
                                                targetState = networkQualityIsolation,
                                                transitionSpec = {
                                                    fadeIn(
                                                        animationSpec = tween(
                                                            durationMillis = 500,
                                                            easing = FastOutSlowInEasing
                                                        )
                                                    ).togetherWith(
                                                        fadeOut(
                                                            animationSpec = tween(
                                                                durationMillis = 500,
                                                                easing = FastOutSlowInEasing
                                                            )
                                                        )
                                                    ).using(
                                                        SizeTransform(
                                                            clip = true,
                                                            sizeAnimationSpec = { _, _ ->
                                                                tween(
                                                                    durationMillis = 500,
                                                                    easing = FastOutSlowInEasing
                                                                )
                                                            }
                                                        )
                                                    )
                                                },
                                                label = "NetworkQualityIsolationTransition"
                                            ) { isolated ->
                                                if (!isolated) {
                                                    SettingItem(
                                                        title = "在线播放音质",
                                                        subtitle = effectiveQuality.label,
                                                        onClick = { showQualityDialog = true },
                                                        modifier = Modifier.testTag("setting_playback_quality")
                                                    )
                                                } else {
                                                    Column(modifier = Modifier.fillMaxWidth()) {
                                                        SettingItem(
                                                            title = "Wi-Fi 默认播放音质",
                                                            subtitle = effectiveWifiQuality.label,
                                                            onClick = { showWifiQualityDialog = true },
                                                            modifier = Modifier.testTag("setting_wifi_playback_quality")
                                                        )

                                                        SettingsInnerDivider()

                                                        SettingItem(
                                                            title = "移动数据默认播放音质",
                                                            subtitle = effectiveCellularQuality.label,
                                                            onClick = { showCellularQualityDialog = true },
                                                            modifier = Modifier.testTag("setting_cellular_playback_quality")
                                                        )
                                                    }
                                                }
                                            }

                                            SettingsInnerDivider()

                                            val specialFallbackChainPreview = remember(specialQualityFallback) {
                                                Akari.NCM.player.api.NcmApi.qualityFallbackOrder(
                                                    targetQuality = QualityLevel.DOLBY,
                                                    specialFallbackTarget = specialQualityFallback
                                                ).joinToString(" > ") { shortQualityChainName(it) }
                                            }
                                            SettingItem(
                                                title = "特殊音质回退起点",
                                                subtitle = specialQualityFallback.label,
                                                onClick = { showSpecialFallbackDialog = true },
                                                modifier = Modifier.testTag("setting_special_quality_fallback")
                                            )

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        sessionManager.setMvNetworkResolutionIsolationEnabled(!mvNetworkIsolation)
                                                    }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_mv_network_isolation"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "Wi-Fi / 移动数据 MV 清晰度隔离",
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    fontWeight = FontWeight.Medium,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = mvNetworkIsolation,
                                                    onCheckedChange = { sessionManager.setMvNetworkResolutionIsolationEnabled(it) }
                                                )
                                            }

                                            SettingsInnerDivider()

                                            if (!mvNetworkIsolation) {
                                                SettingItem(
                                                    title = "默认 MV 清晰度",
                                                    subtitle = mvResolution.label,
                                                    onClick = { showMvResPickerMode = "mv_unified" },
                                                    modifier = Modifier.testTag("setting_mv_resolution")
                                                )
                                            } else {
                                                SettingItem(
                                                    title = "Wi-Fi 默认 MV 清晰度",
                                                    subtitle = mvWifiResolution.label,
                                                    onClick = { showMvResPickerMode = "mv_wifi" },
                                                    modifier = Modifier.testTag("setting_mv_wifi_resolution")
                                                )
                                                SettingsInnerDivider()
                                                SettingItem(
                                                    title = "移动数据默认 MV 清晰度",
                                                    subtitle = mvCellularResolution.label,
                                                    onClick = { showMvResPickerMode = "mv_cellular" },
                                                    modifier = Modifier.testTag("setting_mv_cellular_resolution")
                                                )
                                            }

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        sessionManager.setBgVideoResolutionSeparated(!bgVideoResSeparated)
                                                    }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_bg_video_res_separated"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "动态背景清晰度独立设置",
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    fontWeight = FontWeight.Medium,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = bgVideoResSeparated,
                                                    onCheckedChange = { sessionManager.setBgVideoResolutionSeparated(it) }
                                                )
                                            }

                                            if (bgVideoResSeparated) {
                                                SettingsInnerDivider()
                                                if (!mvNetworkIsolation) {
                                                    SettingItem(
                                                        title = "动态背景清晰度",
                                                        subtitle = bgVideoResolution.label,
                                                        onClick = { showMvResPickerMode = "bg_unified" },
                                                        modifier = Modifier.testTag("setting_bg_video_resolution")
                                                    )
                                                } else {
                                                    SettingItem(
                                                        title = "Wi-Fi 动态背景清晰度",
                                                        subtitle = bgVideoWifiResolution.label,
                                                        onClick = { showMvResPickerMode = "bg_wifi" },
                                                        modifier = Modifier.testTag("setting_bg_video_wifi_resolution")
                                                    )
                                                    SettingsInnerDivider()
                                                    SettingItem(
                                                        title = "移动数据动态背景清晰度",
                                                        subtitle = bgVideoCellularResolution.label,
                                                        onClick = { showMvResPickerMode = "bg_cellular" },
                                                        modifier = Modifier.testTag("setting_bg_video_cellular_resolution")
                                                    )
                                                }
                                            }

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        sessionManager.setMvAutoResumeMusicOnExitEnabled(!mvAutoResumeMusic)
                                                    }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_mv_auto_resume_music"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "退出 MV 自动续播音乐",
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    fontWeight = FontWeight.Medium,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = mvAutoResumeMusic,
                                                    onCheckedChange = { sessionManager.setMvAutoResumeMusicOnExitEnabled(it) }
                                                )
                                            }

                                            if (videoCacheManager != null) {
                                                SettingsInnerDivider()
                                                val cacheSizeLabel = remember(videoCacheBytes) {
                                                    val mb = videoCacheBytes / (1024.0 * 1024.0)
                                                    String.format("%.1f MB", mb)
                                                }
                                                SettingItem(
                                                    title = "清理视频缓存",
                                                    subtitle = cacheSizeLabel,
                                                    onClick = {
                                                        scope.launch(Dispatchers.IO) {
                                                            videoCacheManager.clearCache()
                                                            val after = videoCacheManager.getCacheSizeBytes()
                                                            kotlinx.coroutines.withContext(Dispatchers.Main) {
                                                                videoCacheBytes = after
                                                                Toast.makeText(context, "视频缓存已清理", Toast.LENGTH_SHORT).show()
                                                            }
                                                        }
                                                    },
                                                    modifier = Modifier.testTag("setting_clear_video_cache")
                                                )
                                            }

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { showLoudnessDialog = true }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_volume_normalization"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "音量均衡 (EBU R128 / ITU-R BS.1770)",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = volumeNormalizationEnabled,
                                                    onCheckedChange = { ThemePrefs.volumeNormalizationEnabled = it },
                                                    modifier = Modifier.testTag("switch_volume_normalization")
                                                )
                                            }

                                            AnimatedVisibility(
                                                visible = volumeNormalizationEnabled,
                                                enter = fadeIn(tween(300)) + expandVertically(tween(300)),
                                                exit = fadeOut(tween(200)) + shrinkVertically(tween(200))
                                            ) {
                                                Column(modifier = Modifier.fillMaxWidth()) {
                                                    SettingsInnerDivider()

                                                    Column(
                                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 18.dp, vertical = 12.dp)
                                                            .testTag("setting_loudness_offset")
                                                    ) {
                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .heightIn(min = 48.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.SpaceBetween
                                                        ) {
                                                            Text(
                                                                text = "响度偏移 (Loudness Offset)",
                                                                style = MaterialTheme.typography.bodyLarge,
                                                                color = MaterialTheme.colorScheme.onSurface,
                                                                fontWeight = FontWeight.Medium
                                                            )
                                                            val isOffsetModified = when (loudnessOffsetMode) {
                                                                LoudnessOffsetMode.VOLUME_PERCENT ->
                                                                    loudnessOffsetPercent != ThemePrefs.LOUDNESS_OFFSET_PERCENT_DEFAULT
                                                                LoudnessOffsetMode.TARGET_DB ->
                                                                    loudnessOffsetTenthsDb != ThemePrefs.LOUDNESS_OFFSET_TENTHS_DB_DEFAULT
                                                            }
                                                            if (isOffsetModified) {
                                                                TextButton(
                                                                    onClick = {
                                                                        when (loudnessOffsetMode) {
                                                                            LoudnessOffsetMode.VOLUME_PERCENT ->
                                                                                ThemePrefs.loudnessOffsetPercent = ThemePrefs.LOUDNESS_OFFSET_PERCENT_DEFAULT
                                                                            LoudnessOffsetMode.TARGET_DB ->
                                                                                ThemePrefs.loudnessOffsetTenthsDb = ThemePrefs.LOUDNESS_OFFSET_TENTHS_DB_DEFAULT
                                                                        }
                                                                    },
                                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                                                    modifier = Modifier
                                                                        .heightIn(min = 28.dp)
                                                                        .testTag("btn_loudness_offset_reset")
                                                                ) {
                                                                    Text("重置", style = MaterialTheme.typography.labelMedium)
                                                                }
                                                            }
                                                        }

                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                        ) {
                                                            LoudnessOffsetMode.entries.forEach { mode ->
                                                                val selected = loudnessOffsetMode == mode
                                                                val tag = if (mode == LoudnessOffsetMode.VOLUME_PERCENT) {
                                                                    "loudness_offset_mode_percent"
                                                                } else {
                                                                    "loudness_offset_mode_db"
                                                                }
                                                                Surface(
                                                                    shape = RoundedCornerShape(12.dp),
                                                                    color = if (selected) {
                                                                        MaterialTheme.colorScheme.primaryContainer
                                                                    } else {
                                                                        MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)
                                                                    },
                                                                    modifier = Modifier
                                                                        .weight(1f)
                                                                        .clip(RoundedCornerShape(12.dp))
                                                                        .clickable { ThemePrefs.loudnessOffsetMode = mode }
                                                                        .testTag(tag)
                                                                ) {
                                                                    Box(
                                                                        modifier = Modifier
                                                                            .fillMaxWidth()
                                                                            .padding(vertical = 10.dp),
                                                                        contentAlignment = Alignment.Center
                                                                    ) {
                                                                        Text(
                                                                            text = mode.label,
                                                                            style = MaterialTheme.typography.labelLarge,
                                                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                                            color = if (selected) {
                                                                                MaterialTheme.colorScheme.onPrimaryContainer
                                                                            } else {
                                                                                MaterialTheme.colorScheme.onSurfaceVariant
                                                                            }
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                        }

                                                        val offsetDb = ThemePrefs.computeLoudnessOffsetDb(
                                                            mode = loudnessOffsetMode,
                                                            percent = loudnessOffsetPercent,
                                                            tenthsDb = loudnessOffsetTenthsDb
                                                        )
                                                        val effectiveTarget = targetLoudnessLufs + offsetDb
                                                        val currentValueLabel = when (loudnessOffsetMode) {
                                                            LoudnessOffsetMode.VOLUME_PERCENT -> "${loudnessOffsetPercent}%"
                                                            LoudnessOffsetMode.TARGET_DB -> {
                                                                val db = loudnessOffsetTenthsDb / 10.0f
                                                                val sign = if (db > 0f) "+" else ""
                                                                "${sign}${String.format(java.util.Locale.US, "%.1f", db)} dB"
                                                            }
                                                        }

                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.SpaceBetween
                                                        ) {
                                                            Text(
                                                                text = currentValueLabel,
                                                                style = MaterialTheme.typography.titleMedium,
                                                                fontWeight = FontWeight.Bold,
                                                                color = MaterialTheme.colorScheme.primary,
                                                                modifier = Modifier.testTag("loudness_offset_value_text")
                                                            )
                                                            Text(
                                                                text = "等效目标 ${String.format(java.util.Locale.US, "%.1f", effectiveTarget)} LUFS",
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }

                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                        ) {
                                                            IconButton(
                                                                onClick = {
                                                                    when (loudnessOffsetMode) {
                                                                        LoudnessOffsetMode.VOLUME_PERCENT ->
                                                                            ThemePrefs.loudnessOffsetPercent = loudnessOffsetPercent - 1
                                                                        LoudnessOffsetMode.TARGET_DB ->
                                                                            ThemePrefs.loudnessOffsetTenthsDb = loudnessOffsetTenthsDb - 1
                                                                    }
                                                                },
                                                                enabled = when (loudnessOffsetMode) {
                                                                    LoudnessOffsetMode.VOLUME_PERCENT ->
                                                                        loudnessOffsetPercent > ThemePrefs.LOUDNESS_OFFSET_PERCENT_MIN
                                                                    LoudnessOffsetMode.TARGET_DB ->
                                                                        loudnessOffsetTenthsDb > ThemePrefs.LOUDNESS_OFFSET_TENTHS_DB_MIN
                                                                },
                                                                modifier = Modifier
                                                                    .size(34.dp)
                                                                    .testTag("btn_loudness_offset_dec")
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Rounded.Remove,
                                                                    contentDescription = "减小响度偏移",
                                                                    modifier = Modifier.size(18.dp)
                                                                )
                                                            }

                                                            if (loudnessOffsetMode == LoudnessOffsetMode.VOLUME_PERCENT) {
                                                                AmeSlider(
                                                                    value = loudnessOffsetPercent.toFloat(),
                                                                    onValueChange = { raw ->
                                                                        ThemePrefs.loudnessOffsetPercent = kotlin.math.round(raw).toInt()
                                                                    },
                                                                    valueRange = ThemePrefs.LOUDNESS_OFFSET_PERCENT_MIN.toFloat()..ThemePrefs.LOUDNESS_OFFSET_PERCENT_MAX.toFloat(),
                                                                    steps = (ThemePrefs.LOUDNESS_OFFSET_PERCENT_MAX - ThemePrefs.LOUDNESS_OFFSET_PERCENT_MIN) - 1,
                                                                    modifier = Modifier
                                                                        .weight(1f)
                                                                        .testTag("slider_loudness_offset")
                                                                )
                                                            } else {
                                                                AmeSlider(
                                                                    value = loudnessOffsetTenthsDb.toFloat(),
                                                                    onValueChange = { raw ->
                                                                        ThemePrefs.loudnessOffsetTenthsDb = kotlin.math.round(raw).toInt()
                                                                    },
                                                                    valueRange = ThemePrefs.LOUDNESS_OFFSET_TENTHS_DB_MIN.toFloat()..ThemePrefs.LOUDNESS_OFFSET_TENTHS_DB_MAX.toFloat(),
                                                                    steps = (ThemePrefs.LOUDNESS_OFFSET_TENTHS_DB_MAX - ThemePrefs.LOUDNESS_OFFSET_TENTHS_DB_MIN) - 1,
                                                                    modifier = Modifier
                                                                        .weight(1f)
                                                                        .testTag("slider_loudness_offset")
                                                                )
                                                            }

                                                            IconButton(
                                                                onClick = {
                                                                    when (loudnessOffsetMode) {
                                                                        LoudnessOffsetMode.VOLUME_PERCENT ->
                                                                            ThemePrefs.loudnessOffsetPercent = loudnessOffsetPercent + 1
                                                                        LoudnessOffsetMode.TARGET_DB ->
                                                                            ThemePrefs.loudnessOffsetTenthsDb = loudnessOffsetTenthsDb + 1
                                                                    }
                                                                },
                                                                enabled = when (loudnessOffsetMode) {
                                                                    LoudnessOffsetMode.VOLUME_PERCENT ->
                                                                        loudnessOffsetPercent < ThemePrefs.LOUDNESS_OFFSET_PERCENT_MAX
                                                                    LoudnessOffsetMode.TARGET_DB ->
                                                                        loudnessOffsetTenthsDb < ThemePrefs.LOUDNESS_OFFSET_TENTHS_DB_MAX
                                                                },
                                                                modifier = Modifier
                                                                    .size(34.dp)
                                                                    .testTag("btn_loudness_offset_inc")
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Rounded.Add,
                                                                    contentDescription = "增大响度偏移",
                                                                    modifier = Modifier.size(18.dp)
                                                                )
                                                            }
                                                        }

                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = 38.dp),
                                                            horizontalArrangement = Arrangement.SpaceBetween
                                                        ) {
                                                            Text(
                                                                text = if (loudnessOffsetMode == LoudnessOffsetMode.VOLUME_PERCENT) "80%" else "-2.5 dB",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                            Text(
                                                                text = if (loudnessOffsetMode == LoudnessOffsetMode.VOLUME_PERCENT) "125%" else "+2.5 dB",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                    }

                                                    SettingsInnerDivider()

                                                    Column(
                                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 18.dp, vertical = 12.dp)
                                                            .testTag("setting_loudness_prefetch")
                                                    ) {
                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .heightIn(min = 36.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.SpaceBetween
                                                        ) {
                                                            Text(
                                                                text = "音量均衡预加载",
                                                                style = MaterialTheme.typography.bodyLarge,
                                                                color = MaterialTheme.colorScheme.onSurface,
                                                                fontWeight = FontWeight.Medium
                                                            )
                                                            Row(
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                            ) {
                                                                if (loudnessPrefetchCount != ThemePrefs.LOUDNESS_PREFETCH_COUNT_DEFAULT) {
                                                                    TextButton(
                                                                        onClick = {
                                                                            ThemePrefs.loudnessPrefetchCount = ThemePrefs.LOUDNESS_PREFETCH_COUNT_DEFAULT
                                                                        },
                                                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                                                        modifier = Modifier
                                                                            .heightIn(min = 28.dp)
                                                                            .testTag("btn_loudness_prefetch_reset")
                                                                    ) {
                                                                        Text("重置", style = MaterialTheme.typography.labelMedium)
                                                                    }
                                                                }
                                                                val isPrefetchDisabled = loudnessPrefetchCount == 0
                                                                Surface(
                                                                    shape = RoundedCornerShape(10.dp),
                                                                    color = if (isPrefetchDisabled) {
                                                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                                                    } else {
                                                                        MaterialTheme.colorScheme.primaryContainer
                                                                    }
                                                                ) {
                                                                    Text(
                                                                        text = if (isPrefetchDisabled) {
                                                                            "已禁用 (0 首)"
                                                                        } else {
                                                                            "${loudnessPrefetchCount} 首"
                                                                        },
                                                                        style = MaterialTheme.typography.labelMedium,
                                                                        fontWeight = FontWeight.Bold,
                                                                        color = if (isPrefetchDisabled) {
                                                                            MaterialTheme.colorScheme.onSurfaceVariant
                                                                        } else {
                                                                            MaterialTheme.colorScheme.onPrimaryContainer
                                                                        },
                                                                        modifier = Modifier
                                                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                                                            .testTag("loudness_prefetch_value_text")
                                                                    )
                                                                }
                                                            }
                                                        }

                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                        ) {
                                                            IconButton(
                                                                onClick = {
                                                                    ThemePrefs.loudnessPrefetchCount = loudnessPrefetchCount - 1
                                                                },
                                                                enabled = loudnessPrefetchCount > ThemePrefs.LOUDNESS_PREFETCH_COUNT_MIN,
                                                                modifier = Modifier
                                                                    .size(34.dp)
                                                                    .testTag("btn_loudness_prefetch_dec")
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Rounded.Remove,
                                                                    contentDescription = "减少预加载曲目数",
                                                                    modifier = Modifier.size(18.dp)
                                                                )
                                                            }

                                                            AmeSlider(
                                                                value = loudnessPrefetchCount.toFloat(),
                                                                onValueChange = { raw ->
                                                                    ThemePrefs.loudnessPrefetchCount = kotlin.math.round(raw).toInt()
                                                                },
                                                                valueRange = ThemePrefs.LOUDNESS_PREFETCH_COUNT_MIN.toFloat()..ThemePrefs.LOUDNESS_PREFETCH_COUNT_MAX.toFloat(),
                                                                steps = (ThemePrefs.LOUDNESS_PREFETCH_COUNT_MAX - ThemePrefs.LOUDNESS_PREFETCH_COUNT_MIN) - 1,
                                                                modifier = Modifier
                                                                    .weight(1f)
                                                                    .testTag("slider_loudness_prefetch")
                                                            )

                                                            IconButton(
                                                                onClick = {
                                                                    ThemePrefs.loudnessPrefetchCount = loudnessPrefetchCount + 1
                                                                },
                                                                enabled = loudnessPrefetchCount < ThemePrefs.LOUDNESS_PREFETCH_COUNT_MAX,
                                                                modifier = Modifier
                                                                    .size(34.dp)
                                                                    .testTag("btn_loudness_prefetch_inc")
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Rounded.Add,
                                                                    contentDescription = "增加预加载曲目数",
                                                                    modifier = Modifier.size(18.dp)
                                                                )
                                                            }
                                                        }

                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = 38.dp),
                                                            horizontalArrangement = Arrangement.SpaceBetween
                                                        ) {
                                                            Text(
                                                                text = "0 首 (禁用)",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                            Text(
                                                                text = "默认 ${ThemePrefs.LOUDNESS_PREFETCH_COUNT_DEFAULT} 首",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                            Text(
                                                                text = "${ThemePrefs.LOUDNESS_PREFETCH_COUNT_MAX} 首",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                    }
                                                }
                                            }

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { showParametricEqSheet = true }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_parametric_eq"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "参数均衡器 (PEQ)",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = eqState.isEnabled,
                                                    onCheckedChange = { eqCallbacks.onSetEnabled(it) },
                                                    modifier = Modifier.testTag("switch_parametric_eq")
                                                )
                                            }

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { ThemePrefs.playbackFadeEnabled = !playbackFadeEnabled }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_playback_fade"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "播放淡入与淡出",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = playbackFadeEnabled,
                                                    onCheckedChange = { ThemePrefs.playbackFadeEnabled = it },
                                                    modifier = Modifier.testTag("switch_playback_fade")
                                                )
                                            }

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { ThemePrefs.shuffleQueueUseOriginalOrder = !shuffleQueueUseOriginalOrder }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_shuffle_queue_order"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "随机播放时使用原始歌单顺序",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = shuffleQueueUseOriginalOrder,
                                                    onCheckedChange = { ThemePrefs.shuffleQueueUseOriginalOrder = it },
                                                    modifier = Modifier.testTag("switch_shuffle_queue_order")
                                                )
                                            }

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { ThemePrefs.neteaseScrobbleEnabled = !neteaseScrobbleEnabled }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_netease_scrobble"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "同步听歌记录到网易云",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = neteaseScrobbleEnabled,
                                                    onCheckedChange = { ThemePrefs.neteaseScrobbleEnabled = it },
                                                    modifier = Modifier.testTag("switch_netease_scrobble")
                                                )
                                            }

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { ThemePrefs.keepPlayingOnTaskRemoved = !keepPlayingOnTaskRemoved }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_keep_playing_on_task_removed"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "划除近期任务时保持播放",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = keepPlayingOnTaskRemoved,
                                                    onCheckedChange = { ThemePrefs.keepPlayingOnTaskRemoved = it },
                                                    modifier = Modifier.testTag("switch_keep_playing_on_task_removed")
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            SettingsCategory.APPEARANCE -> {
                                item(key = "appearance_section") {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        SectionHeader("主题与外观")
                                        SettingsGroupCard {
                                            SettingItem(
                                                title = "应用主题",
                                                subtitle = themeModeDesc,
                                                onClick = { showThemeModeDialog = true }
                                            )

                                            SettingsInnerDivider()

                                            SettingItem(
                                                title = "色彩变体与对比度级别",
                                                subtitle = "${colorVariant.label} · ${contrastLevel.label}",
                                                onClick = { showExpressiveStyleDialog = true },
                                                modifier = Modifier.testTag("setting_color_variant_contrast")
                                            )

                                            SettingsInnerDivider()

                                            SettingItem(
                                                title = "应用字体",
                                                subtitle = selectedFontInfo?.displayName ?: "系统默认",
                                                onClick = { showFontDialog = true },
                                                modifier = Modifier.testTag("setting_app_font")
                                            )

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { ThemePrefs.useMonetColors = !isMonet }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        "动态取色 (Material You)",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                val currentScheme = MaterialTheme.colorScheme
                                                AmeSwitch(
                                                    checked = isMonet,
                                                    onCheckedChange = { newValue ->
                                                        if (!newValue) {
                                                            ThemePrefs.customAccentColor = currentScheme.primary.toArgb().toLong()
                                                            ThemePrefs.customLightBgColor = currentScheme.surface.toArgb().toLong()
                                                            ThemePrefs.customDarkBgColor = currentScheme.surface.toArgb().toLong()
                                                        }
                                                        ThemePrefs.useMonetColors = newValue
                                                    }
                                                )
                                            }

                                            AnimatedVisibility(
                                                visible = !isMonet,
                                                enter = fadeIn(tween(300)) + expandVertically(tween(300)),
                                                exit = fadeOut(tween(200)) + shrinkVertically(tween(200))
                                            ) {
                                                Column {
                                                    Text(
                                                        "强调色",
                                                        fontSize = 12.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.padding(start = 18.dp, top = 4.dp, bottom = 2.dp)
                                                    )

                                                    val accentOptions = listOf(
                                                        Color(0xFF388E3C), // Green
                                                        Color(0xFF1976D2), // Blue
                                                        Color(0xFF7B1FA2), // Purple
                                                        Color(0xFFD32F2F), // Red
                                                        Color(0xFFF57C00), // Orange
                                                        Color(0xFF0097A7), // Cyan
                                                        Color(0xFFC2185B), // Pink
                                                        Color(0xFF303F9F)  // Indigo
                                                    )

                                                    ColorPickerRow(
                                                        colors = accentOptions,
                                                        selectedColor = Color(accentColorLong.toInt()),
                                                        onColorSelected = {
                                                            val hsl = Akari.NCM.player.ui.theme.colorToHsl(it)
                                                            ThemePrefs.customAccentH = hsl.h
                                                            ThemePrefs.customAccentS = hsl.s
                                                            ThemePrefs.customAccentL = hsl.l
                                                            ThemePrefs.customAccentColor = it.toArgb().toLong()
                                                        },
                                                        onCustomClick = { showCustomAccentDialog = true }
                                                    )
                                                }
                                            }

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { ThemePrefs.useMaterialBackground = !useMaterialBg }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_use_material_bg"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        "Material 取色背景色",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = useMaterialBg,
                                                    onCheckedChange = { ThemePrefs.useMaterialBackground = it },
                                                    modifier = Modifier.testTag("switch_use_material_bg")
                                                )
                                            }

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable(enabled = supportsGlasmio) {
                                                        ThemePrefs.glasmioEnabled = !glasmioEnabled
                                                    }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_glasmio_enabled"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        "Glasmio 液态玻璃",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = if (supportsGlasmio) {
                                                            MaterialTheme.colorScheme.onSurface
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                                        },
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = glasmioEnabled && supportsGlasmio,
                                                    onCheckedChange = { ThemePrefs.glasmioEnabled = it },
                                                    enabled = supportsGlasmio,
                                                    modifier = Modifier.testTag("switch_glasmio_enabled")
                                                )
                                            }

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { ThemePrefs.playerBlurCoverBackground = !playerBlurCoverBg }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_player_blur_cover_bg"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        "播放界面模糊封面背景",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = playerBlurCoverBg,
                                                    onCheckedChange = { ThemePrefs.playerBlurCoverBackground = it },
                                                    modifier = Modifier.testTag("switch_setting_player_blur_cover_bg")
                                                )
                                            }

                                            SettingsInnerDivider()

                                            SettingItem(
                                                title = "播放界面背景模式",
                                                subtitle = playerBackgroundMode.label,
                                                onClick = { showBgModeDialog = true },
                                                modifier = Modifier.testTag("setting_player_background_mode")
                                            )

                                            if (playerBackgroundMode == PlayerBackgroundMode.DYNAMIC_VIDEO) {
                                                SettingsInnerDivider()
                                                SettingItem(
                                                    title = "动态背景填充方式",
                                                    subtitle = dynamicBgFillMode.label,
                                                    onClick = { showBgFillDialog = true },
                                                    modifier = Modifier.testTag("setting_dynamic_bg_fill_mode")
                                                )
                                                SettingsInnerDivider()
                                                SettingItem(
                                                    title = "动态背景片源策略",
                                                    subtitle = dynamicBgSourcePriority.label,
                                                    onClick = { showBgSourceDialog = true },
                                                    modifier = Modifier.testTag("setting_dynamic_bg_source_priority")
                                                )
                                                SettingsInnerDivider()
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable { ThemePrefs.dynamicBgAllowCellular = !dynamicBgAllowCellular }
                                                        .padding(horizontal = 18.dp, vertical = 12.dp)
                                                        .testTag("setting_dynamic_bg_allow_cellular"),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = "移动网络加载动态背景",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    Spacer(modifier = Modifier.width(12.dp))
                                                    AmeSwitch(
                                                        checked = dynamicBgAllowCellular,
                                                        onCheckedChange = { ThemePrefs.dynamicBgAllowCellular = it }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            SettingsCategory.LOCAL_MUSIC -> {
                                item(key = "local_music_section") {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        SectionHeader("本地音乐扫描")
                                        SettingsGroupCard {
                                            SettingItem(
                                                title = "添加本地文件夹",
                                                onClick = { folderPickerLauncher.launch(null) }
                                            )
                                            SettingsInnerDivider()
                                            SettingItem(
                                                title = "重新扫描本地文件",
                                                onClick = {
                                                    scope.launch {
                                                        Toast.makeText(context, "正在重新扫描...", Toast.LENGTH_SHORT).show()
                                                        localFolderManager.scanAllFolders()
                                                        Toast.makeText(context, "扫描完成", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            )
                                            SettingsInnerDivider()
                                            SettingItem(
                                                title = "管理已添加的文件夹",
                                                subtitle = if (folderDirsList.isNotEmpty()) "${folderDirsList.size} 个文件夹" else null,
                                                onClick = { showFoldersDialog = true }
                                            )
                                        }
                                    }
                                }
                            }

                            SettingsCategory.DOWNLOAD -> {
                                item(key = "download_section") {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        SectionHeader("下载与离线")
                                        SettingsGroupCard {
                                            SettingItem(
                                                title = "默认下载音质",
                                                subtitle = effectiveDownloadQuality.label,
                                                onClick = { showDownloadQualityDialog = true },
                                                modifier = Modifier.testTag("setting_download_quality")
                                            )

                                            SettingsInnerDivider()

                                            SettingItem(
                                                title = "音频下载路径",
                                                subtitle = UserSessionManager.formatDownloadPathForDisplay(downloadPath),
                                                onClick = { showDownloadPathDialog = true },
                                                modifier = Modifier.testTag("setting_download_path")
                                            )

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        val next = !autoDownloadOnFavorite
                                                        sessionManager.setAutoDownloadOnFavoriteEnabled(next)
                                                        if (next) {
                                                            audioDownloadManager?.triggerAutoDownloadForEligiblePlaylists()
                                                        }
                                                    }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_auto_download_favorite"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "收藏歌单自动下载",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = autoDownloadOnFavorite,
                                                    onCheckedChange = { enabled ->
                                                        sessionManager.setAutoDownloadOnFavoriteEnabled(enabled)
                                                        if (enabled) {
                                                            audioDownloadManager?.triggerAutoDownloadForEligiblePlaylists()
                                                        }
                                                    },
                                                    modifier = Modifier.testTag("switch_auto_download_favorite")
                                                )
                                            }

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        sessionManager.setAutoDownloadWifiOnlyEnabled(!autoDownloadWifiOnly)
                                                    }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_auto_download_wifi_only"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "仅在 Wi-Fi 连接时自动下载",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = autoDownloadWifiOnly,
                                                    onCheckedChange = { sessionManager.setAutoDownloadWifiOnlyEnabled(it) },
                                                    modifier = Modifier.testTag("switch_auto_download_wifi_only")
                                                )
                                            }

                                            if (audioDownloadManager != null) {
                                                val downloadedTracks by audioDownloadManager.downloadedTracks.collectAsState()
                                                val totalBytes = remember(downloadedTracks) {
                                                    audioDownloadManager.totalDownloadedSizeBytes()
                                                }
                                                val sizeSummary = remember(downloadedTracks, totalBytes) {
                                                    if (downloadedTracks.isEmpty()) {
                                                        "暂无已下载歌曲"
                                                    } else {
                                                        val mb = totalBytes / (1024f * 1024f)
                                                        String.format("已下载 %d 首 · 共 %.2f MB", downloadedTracks.size, mb)
                                                    }
                                                }
                                                SettingsInnerDivider()
                                                SettingItem(
                                                    title = "管理已下载音频",
                                                    subtitle = sizeSummary,
                                                    onClick = { showDownloadedTracksDialog = true },
                                                    modifier = Modifier.testTag("setting_manage_downloads")
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            SettingsCategory.LIVE_ISLAND -> {
                                item(key = "live_island_section") {
                                    val toggleLiveIsland: (Boolean) -> Unit = { enabled ->
                                        ThemePrefs.liveIslandEnabled = enabled
                                        if (enabled && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                            if (androidx.core.content.ContextCompat.checkSelfPermission(
                                                    context,
                                                    android.Manifest.permission.POST_NOTIFICATIONS
                                                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                                            ) {
                                                notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                        }
                                    }
                                    val triggerTestIsland: () -> Unit = {
                                        if (android.os.Build.VERSION.SDK_INT >= 36 && !islandManager.canPostLiveUpdates()) {
                                            Toast.makeText(context, "未开启实况通知权限，点击前往开启「实况通知」", Toast.LENGTH_SHORT).show()
                                            islandManager.openPromotedNotificationSettings()
                                        } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                                            androidx.core.content.ContextCompat.checkSelfPermission(
                                                context,
                                                android.Manifest.permission.POST_NOTIFICATIONS
                                            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                                        ) {
                                            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                        } else {
                                            Toast.makeText(context, "正在模拟离开前台并发送实况通知，点击胶囊可返回应用", Toast.LENGTH_SHORT).show()
                                            val activity = context as? android.app.Activity
                                            activity?.moveTaskToBack(true)
                                            islandManager.postTestIslandNotification()
                                            scope.launch {
                                                delay(400)
                                                islandManager.postTestIslandNotification()
                                            }
                                        }
                                    }

                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        SectionHeader("灵动岛与实时播放控制")
                                        SettingsGroupCard {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { toggleLiveIsland(!liveIslandEnabled) }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_live_island"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "启用播放状态与快捷控制实时窗",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = liveIslandEnabled,
                                                    onCheckedChange = toggleLiveIsland,
                                                    modifier = Modifier.testTag("switch_live_island")
                                                )
                                            }

                                            SettingsInnerDivider()

                                            SettingItem(
                                                title = "桌面歌词悬浮窗",
                                                subtitle = when {
                                                    !floatingLyricEnabled -> "已关闭"
                                                    floatingLyricLocked -> "已开启 · 已锁定"
                                                    else -> "已开启"
                                                },
                                                onClick = { showFloatingLyricSheet = true },
                                                modifier = Modifier.testTag("setting_floating_lyric")
                                            )

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { triggerTestIsland() }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_check_island_permission"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "发送上岛测试通知",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                    if (android.os.Build.VERSION.SDK_INT >= 36 && !canPostPromoted) {
                                                        Spacer(modifier = Modifier.height(2.dp))
                                                        Text(
                                                            text = "未开启实况通知权限",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.error
                                                        )
                                                    }
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                FilledTonalButton(
                                                    onClick = { triggerTestIsland() },
                                                    shape = RoundedCornerShape(16.dp),
                                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                                    modifier = Modifier.testTag("btn_check_island_permission")
                                                ) {
                                                    Text(
                                                        text = if (android.os.Build.VERSION.SDK_INT >= 36 && !canPostPromoted) "去开启" else "发送测试",
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            SettingsCategory.UPDATE -> {
                                item(key = "update_section") {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        SectionHeader("软件更新")
                                        SettingsGroupCard {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { showUpdateChannelDialog = true }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_update_channel"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "更新通道",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                    Spacer(modifier = Modifier.height(2.dp))
                                                    Text(
                                                        text = updateChannel.label,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                FilledTonalButton(
                                                    onClick = { showUpdateChannelDialog = true },
                                                    shape = RoundedCornerShape(16.dp),
                                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                                    modifier = Modifier.testTag("btn_switch_update_channel")
                                                ) {
                                                    Text("切换", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { ThemePrefs.autoCheckUpdate = !autoCheckUpdate }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_auto_check_update"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "启动时自动检查更新",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = autoCheckUpdate,
                                                    onCheckedChange = { ThemePrefs.autoCheckUpdate = it },
                                                    modifier = Modifier.testTag("switch_auto_check_update")
                                                )
                                            }

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        if (!isCheckingUpdate) {
                                                            isCheckingUpdate = true
                                                            scope.launch {
                                                                val res = AppUpdateManager.checkUpdate(context, updateChannel)
                                                                isCheckingUpdate = false
                                                                updateResult = res
                                                                showUpdateResultDialog = true
                                                            }
                                                        }
                                                    }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_check_update"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "检查更新",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                    Spacer(modifier = Modifier.height(2.dp))
                                                    Text(
                                                        text = "$currentVersion · ${currentPkgVariant.displayName} (${context.packageName})",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                if (isCheckingUpdate) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(20.dp),
                                                        strokeWidth = 2.dp
                                                    )
                                                } else {
                                                    FilledTonalButton(
                                                        onClick = {
                                                            isCheckingUpdate = true
                                                            scope.launch {
                                                                val res = AppUpdateManager.checkUpdate(context, updateChannel)
                                                                isCheckingUpdate = false
                                                                updateResult = res
                                                                showUpdateResultDialog = true
                                                            }
                                                        },
                                                        shape = RoundedCornerShape(16.dp),
                                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                                        modifier = Modifier.testTag("btn_check_update")
                                                    ) {
                                                        Text("检查", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                item(key = "about_footer") {
                                    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                try {
                                                    uriHandler.openUri("https://github.com/Akiyama-25/Ame-Player")
                                                } catch (_: Exception) {}
                                            }
                                            .padding(vertical = 28.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = "AmePlayer",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = "github.com/Akiyama-25/Ame-Player",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            SettingsCategory.DEBUG -> {
                                item(key = "debug_section") {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        SectionHeader("调试功能")
                                        SettingsGroupCard {
                                            val levelLabel = if (currentLogLevel == LogLevel.ERROR) {
                                                "${currentLogLevel.label} (默认)"
                                            } else {
                                                currentLogLevel.label
                                            }
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { onOpenLog() }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_log_record"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "运行日志",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                    Spacer(modifier = Modifier.height(2.dp))
                                                    Text(
                                                        text = "$levelLabel · ${maxFileSizeKb} KB",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                FilledTonalButton(
                                                    onClick = onOpenLog,
                                                    shape = RoundedCornerShape(16.dp),
                                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                                    modifier = Modifier.testTag("btn_open_log_screen")
                                                ) {
                                                    Text("查看", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }

                                            SettingsInnerDivider()

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { ThemePrefs.showMatchStatus = !showMatchStatus }
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                                    .testTag("setting_show_match_status"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "歌曲匹配列表查看",
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                AmeSwitch(
                                                    checked = showMatchStatus,
                                                    onCheckedChange = { ThemePrefs.showMatchStatus = it },
                                                    modifier = Modifier.testTag("switch_show_match_status")
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        }
                    },
                    overlayContent = {
                        SettingsHeaderBar(
                            title = displayCategory.title,
                            isGlasmioActive = isGlasmioActive,
                            onBack = { selectedCategory = null },
                            backTestTag = "btn_settings_subpage_back"
                        )
                    }
                )
            }
        }
    }

    // ── Material 3 Expressive 色彩变体与对比度级别配置弹窗 ──
    if (showExpressiveStyleDialog) {
        AlertDialog(
            onDismissRequest = { showExpressiveStyleDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Palette,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "色彩变体与对比度级别",
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "对比度级别 (Contrast Level)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    // 自适应按钮组：在竖屏手机上自动纵向堆叠，避免文字变形
                    AdaptiveButtonGroup(
                        buttons = ContrastLevel.entries.map { level ->
                            val isSelected = contrastLevel == level
                            AdaptiveButtonSpec(
                                text = level.label,
                                onClick = { ThemePrefs.contrastLevel = level },
                                icon = if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.Contrast,
                                style = if (isSelected) ExpressiveButtonStyle.FILLED else ExpressiveButtonStyle.TONAL,
                                testTag = "contrast_option_${level.key}"
                            )
                        }
                    )

                    Text(
                        text = contrastLevel.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    Text(
                        text = "Material 3 色彩变体 (Color Variant)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    ColorVariant.entries.forEach { variant ->
                        val isSelected = colorVariant == variant
                        Surface(
                            onClick = { ThemePrefs.colorVariant = variant },
                            shape = RoundedCornerShape(16.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("color_variant_${variant.key}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { ThemePrefs.colorVariant = variant }
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = variant.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer
                                        else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = variant.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = "完成",
                            onClick = { showExpressiveStyleDialog = false },
                            style = ExpressiveButtonStyle.FILLED,
                            testTag = "btn_close_expressive_style_dialog"
                        )
                    )
                )
            }
        )
    }

    if (showLogLevelDialog) {
        AlertDialog(
            onDismissRequest = { showLogLevelDialog = false },
            title = { Text("日志记录等级", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface) },
            text = {
                Column {
                    Text(
                        text = "当前等级: ${currentLogLevel.label}（默认等级: DEBUG）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    LogLevel.entries.forEach { level ->
                        val displayLabel = if (level == LogLevel.DEBUG) "${level.label} (默认)" else level.label
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    AppLogger.setLogLevel(context, level)
                                    showLogLevelDialog = false
                                }
                                .padding(vertical = 10.dp, horizontal = 8.dp)
                                .testTag("log_level_option_${level.name}"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = currentLogLevel == level,
                                onClick = {
                                    AppLogger.setLogLevel(context, level)
                                    showLogLevelDialog = false
                                }
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = displayLabel,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = if (currentLogLevel == level) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = "取消",
                            onClick = { showLogLevelDialog = false },
                            style = ExpressiveButtonStyle.TONAL
                        )
                    )
                )
            }
        )
    }

    if (showLogSizeDialog) {
        var selectedSizeKb by remember { mutableStateOf(maxFileSizeKb) }
        val presets = listOf(64L, 256L, 512L, 1024L, 2048L, 4096L)
        AlertDialog(
            onDismissRequest = { showLogSizeDialog = false },
            title = { Text("自定义日志大小上限", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "当前设置上限: $selectedSizeKb KB（最小 64 KB，默认 1024 KB）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    AmeSlider(
                        value = selectedSizeKb.toFloat().coerceIn(64f, 4096f),
                        onValueChange = { selectedSizeKb = (it.toLong() / 64L).coerceAtLeast(1L) * 64L },
                        valueRange = 64f..4096f,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_log_max_size_kb")
                    )
                    presets.forEach { preset ->
                        val label = if (preset == 1024L) "$preset KB (默认)" else "$preset KB"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedSizeKb = preset }
                                .padding(vertical = 6.dp, horizontal = 8.dp)
                                .testTag("log_size_option_$preset"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selectedSizeKb == preset,
                                onClick = { selectedSizeKb = preset }
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = if (selectedSizeKb == preset) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = "保存",
                            onClick = {
                                AppLogger.setMaxFileSizeKb(context, selectedSizeKb)
                                Toast.makeText(context, "日志上限已设为 ${AppLogger.maxFileSizeKb.value} KB", Toast.LENGTH_SHORT).show()
                                showLogSizeDialog = false
                            },
                            style = ExpressiveButtonStyle.FILLED,
                            testTag = "btn_save_log_size"
                        ),
                        AdaptiveButtonSpec(
                            text = "取消",
                            onClick = { showLogSizeDialog = false },
                            style = ExpressiveButtonStyle.TONAL
                        )
                    )
                )
            }
        )
    }

    if (showParametricEqSheet) {
        Akari.NCM.player.ui.component.ParametricEqSheet(
            eqState = eqState,
            callbacks = eqCallbacks,
            onDismiss = { showParametricEqSheet = false }
        )
    }

    if (showLoudnessDialog) {
        AlertDialog(
            onDismissRequest = { showLoudnessDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("音量均衡设置", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                }
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = "采用三级渐进式响度引擎（P0 本地持久化缓存 → 云端 gain/vd → 11×3s 稀疏抽样 → 实时前瞻 AGC 与 Freeze Gate 兜底），全链路配备末端 4x 过采样真峰值限幅器；启用 USB DAC 硬件独占模式时自动旁路所有响度 DSP。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Text(
                        text = "目标综合响度 (Target Loudness)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    val targets = listOf(
                        Triple(-14.0f, "标准 (-14.0 LUFS)", "默认推荐，与主流流媒体标准一致，兼顾响度与动态"),
                        Triple(-16.0f, "柔和 (-16.0 LUFS)", "温和听感，保留更多安静细节与动态起伏"),
                        Triple(-11.0f, "响亮 (-11.0 LUFS)", "更高响度输出，适合通勤或外放环境"),
                        Triple(-23.0f, "广电参考 (-23.0 LUFS)", "EBU R128 广电参考电平，最大动态余量")
                    )

                    targets.forEach { (lufs, title, desc) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable {
                                    ThemePrefs.targetLoudnessLufs = lufs
                                }
                                .padding(vertical = 4.dp)
                                .testTag("loudness_target_${lufs.toInt()}"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = targetLoudnessLufs == lufs,
                                onClick = { ThemePrefs.targetLoudnessLufs = lufs }
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                                Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { ThemePrefs.loudnessNegativeGainOnly = !loudnessNegativeGainOnly }
                            .testTag("setting_loudness_negative_gain_only"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("仅降不升模式 (Negative Gain Only)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                            Text("仅衰减高于目标响度的曲目，不对低响度/大动态曲目施加正向增益，杜绝任何动态压缩感", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(10.dp))
                        AmeSwitch(
                            checked = loudnessNegativeGainOnly,
                            onCheckedChange = { ThemePrefs.loudnessNegativeGainOnly = it },
                            modifier = Modifier.testTag("switch_loudness_negative_gain_only")
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { ThemePrefs.loudnessPeakLimitEnabled = !loudnessPeakLimitEnabled },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("末端 4x 过采样真峰值限幅 (-1.0 dBTP)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                            Text("在音频管线末端采用 4 倍过采样与 5ms 前瞻限幅，严控采样点间真实峰值不超 -1.0 dBTP", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(10.dp))
                        AmeSwitch(
                            checked = loudnessPeakLimitEnabled,
                            onCheckedChange = { ThemePrefs.loudnessPeakLimitEnabled = it },
                            modifier = Modifier.testTag("switch_loudness_peak_limit")
                        )
                    }
                }
            },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = "完成",
                            onClick = { showLoudnessDialog = false },
                            style = ExpressiveButtonStyle.FILLED
                        )
                    )
                )
            }
        )
    }

    if (showQualityDialog) {
        QualitySelectionDialog(
            title = "选择在线播放音质",
            currentQuality = effectiveQuality,
            userVipTier = userVipTier,
            onSelectQuality = { quality ->
                sessionManager.saveQualityLevel(quality)
                showQualityDialog = false
            },
            onDismiss = { showQualityDialog = false }
        )
    }

    if (showWifiQualityDialog) {
        QualitySelectionDialog(
            title = "选择 Wi-Fi 默认播放音质",
            currentQuality = effectiveWifiQuality,
            userVipTier = userVipTier,
            onSelectQuality = { quality ->
                sessionManager.saveWifiQualityLevel(quality)
                showWifiQualityDialog = false
            },
            onDismiss = { showWifiQualityDialog = false }
        )
    }

    if (showCellularQualityDialog) {
        QualitySelectionDialog(
            title = "选择移动数据默认播放音质",
            currentQuality = effectiveCellularQuality,
            userVipTier = userVipTier,
            onSelectQuality = { quality ->
                sessionManager.saveCellularQualityLevel(quality)
                showCellularQualityDialog = false
            },
            onDismiss = { showCellularQualityDialog = false }
        )
    }

    if (showSpecialFallbackDialog) {
        SpecialQualityFallbackDialog(
            currentFallbackTarget = specialQualityFallback,
            onSelectFallbackTarget = { target ->
                sessionManager.saveSpecialQualityFallbackTarget(target)
                showSpecialFallbackDialog = false
            },
            onDismiss = { showSpecialFallbackDialog = false }
        )
    }

    if (showDownloadQualityDialog) {
        QualitySelectionDialog(
            title = "选择默认下载音质",
            currentQuality = effectiveDownloadQuality,
            userVipTier = userVipTier,
            onSelectQuality = { quality ->
                sessionManager.saveDownloadQualityLevel(quality)
                showDownloadQualityDialog = false
            },
            onDismiss = { showDownloadQualityDialog = false }
        )
    }

    val pickerMode = showMvResPickerMode
    if (pickerMode != null) {
        val currentSelection = when (pickerMode) {
            "mv_wifi" -> mvWifiResolution
            "mv_cellular" -> mvCellularResolution
            "bg_unified" -> bgVideoResolution
            "bg_wifi" -> bgVideoWifiResolution
            "bg_cellular" -> bgVideoCellularResolution
            else -> mvResolution
        }
        val dialogTitle = when (pickerMode) {
            "mv_wifi" -> "Wi-Fi 默认 MV 清晰度"
            "mv_cellular" -> "移动数据默认 MV 清晰度"
            "bg_unified" -> "动态背景清晰度"
            "bg_wifi" -> "Wi-Fi 动态背景清晰度"
            "bg_cellular" -> "移动数据动态背景清晰度"
            else -> "默认 MV 清晰度"
        }
        AlertDialog(
            onDismissRequest = { showMvResPickerMode = null },
            title = { Text(dialogTitle, fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    MvResolution.ORDERED_DESC.forEach { res ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    when (pickerMode) {
                                        "mv_wifi" -> sessionManager.saveMvWifiResolution(res)
                                        "mv_cellular" -> sessionManager.saveMvCellularResolution(res)
                                        "bg_unified" -> sessionManager.saveBgVideoResolution(res)
                                        "bg_wifi" -> sessionManager.saveBgVideoWifiResolution(res)
                                        "bg_cellular" -> sessionManager.saveBgVideoCellularResolution(res)
                                        else -> sessionManager.saveMvResolution(res)
                                    }
                                    showMvResPickerMode = null
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = currentSelection == res, onClick = null)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(res.label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMvResPickerMode = null }) { Text("关闭") }
            }
        )
    }

    if (showBgModeDialog) {
        AlertDialog(
            onDismissRequest = { showBgModeDialog = false },
            title = { Text("播放界面背景模式", fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    PlayerBackgroundMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    ThemePrefs.playerBackgroundMode = mode
                                    showBgModeDialog = false
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = playerBackgroundMode == mode, onClick = null)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(mode.label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBgModeDialog = false }) { Text("关闭") }
            }
        )
    }

    if (showBgFillDialog) {
        AlertDialog(
            onDismissRequest = { showBgFillDialog = false },
            title = { Text("动态背景填充方式", fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    DynamicBgFillMode.entries.forEach { fill ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    ThemePrefs.dynamicBgFillMode = fill
                                    showBgFillDialog = false
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = dynamicBgFillMode == fill, onClick = null)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(fill.label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBgFillDialog = false }) { Text("关闭") }
            }
        )
    }

    if (showBgSourceDialog) {
        AlertDialog(
            onDismissRequest = { showBgSourceDialog = false },
            title = { Text("动态背景片源策略", fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    DynamicBgSourcePriority.entries.forEach { priority ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    ThemePrefs.dynamicBgSourcePriority = priority
                                    showBgSourceDialog = false
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = dynamicBgSourcePriority == priority, onClick = null)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(priority.label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBgSourceDialog = false }) { Text("关闭") }
            }
        )
    }

    if (showFloatingLyricSheet) {
        val hasPerm = floatingLyricController?.hasOverlayPermission()
            ?: runCatching { android.provider.Settings.canDrawOverlays(context) }.getOrDefault(false)
        FloatingLyricSettingsSheet(
            hasOverlayPermission = hasPerm,
            onRequestOverlayPermission = {
                val intent = floatingLyricController?.createOverlayPermissionIntent()
                    ?: android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:${context.packageName}")
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }
            },
            onToggleEnabled = { wantEnabled ->
                if (wantEnabled && !hasPerm) {
                    val intent = floatingLyricController?.createOverlayPermissionIntent()
                        ?: android.content.Intent(
                            android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:${context.packageName}")
                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(intent) }
                } else if (floatingLyricController != null) {
                    floatingLyricController.setEnabled(wantEnabled)
                } else {
                    ThemePrefs.floatingLyricEnabled = wantEnabled
                }
            },
            onToggleLocked = { wantLocked ->
                if (floatingLyricController != null) {
                    floatingLyricController.setLocked(wantLocked)
                } else {
                    ThemePrefs.floatingLyricLocked = wantLocked
                }
            },
            onDismiss = { showFloatingLyricSheet = false }
        )
    }

    if (showDownloadPathDialog) {
        var pathDraft by remember(downloadPath) {
            mutableStateOf(
                if (downloadPath.startsWith("content://", ignoreCase = true)) {
                    UserSessionManager.formatDownloadPathForDisplay(downloadPath)
                } else {
                    downloadPath
                }
            )
        }
        AlertDialog(
            onDismissRequest = { showDownloadPathDialog = false },
            modifier = Modifier.testTag("dialog_download_path"),
            title = {
                Text(
                    "自定义音频下载路径",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "默认路径与网易云音乐一致：${UserSessionManager.DEFAULT_DOWNLOAD_PATH}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = pathDraft,
                        onValueChange = { pathDraft = it },
                        label = { Text("下载目录路径") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_download_path")
                    )
                    AdaptiveButtonGroup(
                        buttons = listOf(
                            AdaptiveButtonSpec(
                                text = "选择系统文件夹",
                                onClick = {
                                    showDownloadPathDialog = false
                                    downloadFolderPickerLauncher.launch(null)
                                },
                                style = ExpressiveButtonStyle.TONAL,
                                testTag = "btn_pick_download_folder"
                            ),
                            AdaptiveButtonSpec(
                                text = "恢复默认",
                                onClick = {
                                    sessionManager.resetDownloadPath()
                                    pathDraft = UserSessionManager.DEFAULT_DOWNLOAD_PATH
                                    Toast.makeText(context, "已恢复默认下载路径", Toast.LENGTH_SHORT).show()
                                },
                                style = ExpressiveButtonStyle.OUTLINED,
                                testTag = "btn_reset_download_path"
                            )
                        )
                    )
                    Text(
                        text = "提示：Android 10 及以上版本默认支持直接写入 Download/ 与 Music/ 子目录；若选择其他目录，请通过「选择系统文件夹」授予写入权限。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = "保存",
                            onClick = {
                                sessionManager.saveDownloadPath(pathDraft)
                                showDownloadPathDialog = false
                                Toast.makeText(
                                    context,
                                    "已保存下载路径: ${UserSessionManager.formatDownloadPathForDisplay(sessionManager.getDownloadPath())}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            style = ExpressiveButtonStyle.FILLED,
                            testTag = "btn_save_download_path"
                        ),
                        AdaptiveButtonSpec(
                            text = "取消",
                            onClick = { showDownloadPathDialog = false },
                            style = ExpressiveButtonStyle.TONAL
                        )
                    )
                )
            }
        )
    }

    if (showDownloadedTracksDialog && audioDownloadManager != null) {
        val downloadedTracks by audioDownloadManager.downloadedTracks.collectAsState()
        AlertDialog(
            onDismissRequest = { showDownloadedTracksDialog = false },
            title = {
                Text(
                    "已下载音频 (${downloadedTracks.size})",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                if (downloadedTracks.isEmpty()) {
                    Text(
                        "暂无已下载音频文件。可在歌曲菜单或播放页快捷功能中下载音频，或开启「收藏自动下载」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        downloadedTracks.forEach { rec ->
                            val sizeMb = rec.fileSizeBytes / (1024f * 1024f)
                            val qualityLabel = QualityLevel.displayLabelFor(rec.actualQualityLevel ?: rec.requestedQuality)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = rec.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = String.format("%s · %s · %.2f MB", rec.artist.ifBlank { "未知歌手" }, qualityLabel, sizeMb),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        audioDownloadManager.deleteDownloadedTrack(rec.songId)
                                        Toast.makeText(context, "已删除下载: ${rec.title}", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "删除已下载文件",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = "关闭",
                            onClick = { showDownloadedTracksDialog = false },
                            style = ExpressiveButtonStyle.TONAL
                        )
                    )
                )
            }
        )
    }

    if (showFontDialog) {
        FontSelectionDialog(
            selectedFontId = selectedFontId,
            importedFonts = importedFonts,
            onDismiss = { showFontDialog = false }
        )
    }

    if (showThemeModeDialog) {
        val currentThemeMode = ThemePrefs.themeFlow.collectAsState().value
        AlertDialog(
            onDismissRequest = { showThemeModeDialog = false },
            title = { Text("选择应用主题", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface) },
            text = {
                Column {
                    listOf(
                        ThemePrefs.THEME_SYSTEM to "跟随系统",
                        ThemePrefs.THEME_LIGHT to "浅色模式",
                        ThemePrefs.THEME_DARK to "深色模式"
                    ).forEach { (mode, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    ThemePrefs.themeMode = mode
                                    showThemeModeDialog = false
                                }
                                .padding(vertical = 12.dp, horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = currentThemeMode == mode,
                                onClick = {
                                    ThemePrefs.themeMode = mode
                                    showThemeModeDialog = false
                                }
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                            Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = "取消",
                            onClick = { showThemeModeDialog = false },
                            style = ExpressiveButtonStyle.TONAL
                        )
                    )
                )
            }
        )
    }

    if (showCustomAccentDialog) {
        var sliderH by remember { mutableFloatStateOf(ThemePrefs.customAccentH) }
        var sliderS by remember { mutableFloatStateOf(ThemePrefs.customAccentS) }
        var sliderL by remember { mutableFloatStateOf(ThemePrefs.customAccentL) }

        AlertDialog(
            onDismissRequest = { showCustomAccentDialog = false },
            title = { Text("自定义强调色", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(bottom = 16.dp)
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Akari.NCM.player.ui.theme.hslToColor(sliderH, sliderS, sliderL))
                    )

                    Text("色相", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AmeSlider(
                        value = sliderH,
                        onValueChange = { sliderH = it },
                        valueRange = 0f..360f
                    )

                    Text("饱和度", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AmeSlider(
                        value = sliderS,
                        onValueChange = { sliderS = it },
                        valueRange = 0f..100f
                    )

                    Text("明度", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AmeSlider(
                        value = sliderL,
                        onValueChange = { sliderL = it },
                        valueRange = 0f..100f
                    )
                }
            },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = "应用",
                            onClick = {
                                ThemePrefs.customAccentH = sliderH
                                ThemePrefs.customAccentS = sliderS
                                ThemePrefs.customAccentL = sliderL
                                ThemePrefs.customAccentColor = Akari.NCM.player.ui.theme.hslToArgbLong(sliderH, sliderS, sliderL)
                                showCustomAccentDialog = false
                            },
                            style = ExpressiveButtonStyle.FILLED
                        ),
                        AdaptiveButtonSpec(
                            text = "取消",
                            onClick = { showCustomAccentDialog = false },
                            style = ExpressiveButtonStyle.TONAL
                        )
                    )
                )
            }
        )
    }

    if (showProfileDetailDialog && userProfile != null) {
        UserProfileDetailDialog(
            userProfile = userProfile!!,
            onDismiss = { showProfileDetailDialog = false },
            onLogout = {
                sessionManager.clearSession()
                NeteaseWebLoginHelper.clearWebViewCookies()
                showProfileDetailDialog = false
                Toast.makeText(context, "已退出登录", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (showFoldersDialog) {
        AlertDialog(
            onDismissRequest = { showFoldersDialog = false },
            title = { Text("管理本地文件夹", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface) },
            text = {
                if (folderDirsList.isEmpty()) {
                    Text("暂无已添加的文件夹", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    androidx.compose.foundation.lazy.LazyColumn {
                        items(folderDirsList) { dir ->
                            val pathName = android.net.Uri.parse(dir).lastPathSegment ?: dir
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(modifier = Modifier.width(16.dp))
                                Text(
                                    text = android.net.Uri.decode(pathName),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = {
                                        localFolderManager.removeDirectory(dir)
                                        folderDirsList = localFolderManager.getDirectories().toList()
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "移除",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = "关闭",
                            onClick = { showFoldersDialog = false },
                            style = ExpressiveButtonStyle.TONAL
                        )
                    )
                )
            }
        )
    }

    if (showHomepageModeDialog) {
        AlertDialog(
            onDismissRequest = { showHomepageModeDialog = false },
            title = { Text("选择首页展示模式", fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    val modes = listOf(
                        Akari.NCM.player.core.HomepageMode.APP_LIKE to "类官方 APP 首页体验",
                        Akari.NCM.player.core.HomepageMode.DAILY_ONLY to "仅获取每日推荐歌单 (需登录)",
                        Akari.NCM.player.core.HomepageMode.HIGH_QUALITY_ONLY to "仅获取精品歌单 / 网友精选碟"
                    )
                    modes.forEach { (mode, desc) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    sessionManager.saveHomepageMode(mode)
                                    showHomepageModeDialog = false
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = homepageMode == mode,
                                onClick = null
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(desc)
                        }
                    }
                }
            },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = "取消",
                            onClick = { showHomepageModeDialog = false },
                            style = ExpressiveButtonStyle.TONAL
                        )
                    )
                )
            }
        )
    }

    if (showWebLoginDialog) {
        Dialog(
            onDismissRequest = { showWebLoginDialog = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false
            )
        ) {
            WebViewLoginScreen(
                sessionManager = sessionManager,
                ncmApi = ncmApi,
                onLoginSuccess = {
                    showWebLoginDialog = false
                    Toast.makeText(context, "网易云账号登录成功！", Toast.LENGTH_SHORT).show()
                },
                onBack = { showWebLoginDialog = false }
            )
        }
    }

    if (showUpdateChannelDialog) {
        AlertDialog(
            onDismissRequest = { showUpdateChannelDialog = false },
            title = { Text("选择更新通道", fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(
                        text = "选择您偏好的更新接收通道。更新将始终绑定当前包名 (${AppPackageVariant.fromContext(context).packageName})。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    UpdateChannel.entries.forEach { ch ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    ThemePrefs.updateChannel = ch
                                    showUpdateChannelDialog = false
                                    Toast.makeText(context, "已切换至 ${ch.label}", Toast.LENGTH_SHORT).show()
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = updateChannel == ch,
                                onClick = {
                                    ThemePrefs.updateChannel = ch
                                    showUpdateChannelDialog = false
                                    Toast.makeText(context, "已切换至 ${ch.label}", Toast.LENGTH_SHORT).show()
                                }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(text = ch.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    text = if (ch == UpdateChannel.RELEASE) {
                                        "稳定正式版本，直接下载官方发布的完整安装包"
                                    } else {
                                        "同时检测 Release 与 Action 通道，构建分支相同时优先使用 Release，否则获取最新测试构建"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = "完成",
                            onClick = { showUpdateChannelDialog = false },
                            style = ExpressiveButtonStyle.FILLED
                        )
                    )
                )
            }
        )
    }

    if (showUpdateResultDialog && updateResult != null) {
        UpdateResultDialog(
            result = updateResult!!,
            onDismiss = { showUpdateResultDialog = false }
        )
    }
}

@Composable
private fun SettingsCategoryRow(
    category: SettingsCategory,
    subtitle: String? = null,
    icon: ImageVector,
    iconContainerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    iconTint: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    avatarUrl: String? = null,
    avatarFallbackChar: Char? = null,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(category.testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!avatarUrl.isNullOrBlank()) {
                AsyncImage(
                    model = avatarUrl,
                    contentDescription = category.title,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(iconContainerColor),
                    contentScale = ContentScale.Crop
                )
            } else if (avatarFallbackChar != null) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(iconContainerColor),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = avatarFallbackChar.toString(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = iconTint
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(iconContainerColor),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = category.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 6.dp)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsHeaderBar(
    title: String,
    isGlasmioActive: Boolean,
    onBack: () -> Unit,
    backTestTag: String? = null
) {
    if (isGlasmioActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                            MaterialTheme.colorScheme.background.copy(alpha = 0.65f),
                            Color.Transparent
                        )
                    )
                )
                .padding(top = statusBarTop + 8.dp, bottom = 10.dp, start = 16.dp, end = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AmeGlasmioIconButton(
                    onClick = onBack,
                    icon = Icons.Rounded.ArrowBack,
                    contentDescription = "返回",
                    modifier = if (backTestTag != null) Modifier.testTag(backTestTag) else Modifier
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    } else {
        TopAppBar(
            title = {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold
                )
            },
            navigationIcon = {
                IconButton(
                    onClick = onBack,
                    modifier = if (backTestTag != null) Modifier.testTag(backTestTag) else Modifier
                ) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "返回")
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background
            )
        )
    }
}

@Composable
private fun SettingsGroupCard(
    content: @Composable ColumnScope.() -> Unit
) {
    AmeAdaptiveGroupCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        content = content
    )
}

@Composable
private fun SettingsInnerDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 18.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    )
}

@Composable
private fun SettingItem(
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        color = Color.Transparent,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun UserProfileDetailDialog(
    userProfile: UserProfile,
    onDismiss: () -> Unit,
    onLogout: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("个人信息", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (userProfile.avatarUrl.isNotBlank()) {
                    AsyncImage(
                        model = userProfile.avatarUrl,
                        contentDescription = "用户头像",
                        modifier = Modifier
                            .size(80.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(80.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.AccountCircle,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        userProfile.nickname.ifBlank { "网易云用户" },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    if (userProfile.vipTier != VipTier.NONE) {
                        Spacer(modifier = Modifier.width(8.dp))
                        SuggestionChip(
                            onClick = {},
                            label = { Text(userProfile.vipTier.badgeText, fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                            modifier = Modifier.height(24.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("用户 ID", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(userProfile.userId.toString(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        }
                        if (userProfile.signature.isNotBlank()) {
                            HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                            Text("个性签名", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(userProfile.signature, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = {
            AdaptiveButtonGroup(
                buttons = listOf(
                    AdaptiveButtonSpec(
                        text = "退出登录",
                        onClick = onLogout,
                        icon = Icons.Rounded.Logout,
                        style = ExpressiveButtonStyle.OUTLINED,
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    AdaptiveButtonSpec(
                        text = "关闭",
                        onClick = onDismiss,
                        style = ExpressiveButtonStyle.TONAL
                    )
                )
            )
        }
    )
}

@Composable
private fun ColorPickerRow(
    colors: List<Color>,
    selectedColor: Color,
    onColorSelected: (Color) -> Unit,
    onCustomClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        colors.forEach { color ->
            val isSelected = selectedColor.toArgb() == color.toArgb()
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(color)
                    .clickable { onColorSelected(color) },
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = null,
                        tint = if (color.luminance() > 0.5f) Color.Black else Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(
                    Brush.sweepGradient(
                        listOf(
                            Color.Red, Color.Yellow, Color.Cyan,
                            Color.Blue, Color.Magenta, Color.Red
                        )
                    )
                )
                .clickable { onCustomClick() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.Edit,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

private fun shortQualityChainName(quality: QualityLevel): String = when (quality) {
    QualityLevel.DOLBY -> "杜比全景音"
    QualityLevel.VIVID -> "臻音全景音"
    QualityLevel.SKY -> "沉浸环绕音"
    QualityLevel.JYMASTER -> "超清母带"
    QualityLevel.JYEFFECT -> "高清臻音"
    QualityLevel.HIRES -> "Hi-Res"
    QualityLevel.LOSSLESS -> "无损"
    QualityLevel.EXHIGH -> "极高"
    QualityLevel.STANDARD -> "标准"
}

@Composable
private fun SpecialQualityFallbackDialog(
    currentFallbackTarget: QualityLevel,
    onSelectFallbackTarget: (QualityLevel) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("special_quality_fallback_dialog"),
        title = {
            Column {
                Text(
                    "特殊音质回退起点",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "当歌曲不支持所选特殊音质（杜比全景音 / 臻音全景音 / 沉浸环绕音）时，依次尝试特殊链路后从下方所选普通音质开始继续回退",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                QualityLevel.SPECIAL_FALLBACK_OPTIONS.forEach { option ->
                    val isSelected = currentFallbackTarget == option
                    val chainPreview = remember(option) {
                        Akari.NCM.player.api.NcmApi.qualityFallbackOrder(
                            targetQuality = QualityLevel.DOLBY,
                            specialFallbackTarget = option
                        ).joinToString(" > ") { shortQualityChainName(it) }
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                        } else {
                            Color.Transparent
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelectFallbackTarget(option) }
                            .testTag("special_fallback_option_${option.value}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = { onSelectFallbackTarget(option) }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "示例链路: $chainPreview",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            AdaptiveButtonGroup(
                buttons = listOf(
                    AdaptiveButtonSpec(
                        text = "取消",
                        onClick = onDismiss,
                        style = ExpressiveButtonStyle.TONAL
                    )
                )
            )
        }
    )
}

@Composable
private fun QualitySelectionDialog(
    title: String = "选择在线播放音质",
    currentQuality: QualityLevel,
    userVipTier: VipTier,
    onSelectQuality: (QualityLevel) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    title,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "当前账号权益: ${userVipTier.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "特殊音质",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
                QualityLevel.SPECIAL_CHAIN.forEach { quality ->
                    SettingsQualityOptionRow(
                        quality = quality,
                        currentQuality = currentQuality,
                        userVipTier = userVipTier,
                        onSelectQuality = onSelectQuality
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "普通音质",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
                QualityLevel.NORMAL_CHAIN.forEach { quality ->
                    SettingsQualityOptionRow(
                        quality = quality,
                        currentQuality = currentQuality,
                        userVipTier = userVipTier,
                        onSelectQuality = onSelectQuality
                    )
                }
            }
        },
        confirmButton = {
            AdaptiveButtonGroup(
                buttons = listOf(
                    AdaptiveButtonSpec(
                        text = "取消",
                        onClick = onDismiss,
                        style = ExpressiveButtonStyle.TONAL
                    )
                )
            )
        }
    )
}

@Composable
private fun SettingsQualityOptionRow(
    quality: QualityLevel,
    currentQuality: QualityLevel,
    userVipTier: VipTier,
    onSelectQuality: (QualityLevel) -> Unit
) {
    val isUnlocked = quality.requiredVipTier.level <= userVipTier.level
    val isSelected = currentQuality == quality
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        } else {
            Color.Transparent
        },
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (isUnlocked) 1f else 0.48f)
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = isUnlocked) { onSelectQuality(quality) }
            .testTag("quality_option_${quality.value}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(
                selected = isSelected,
                onClick = if (isUnlocked) ({ onSelectQuality(quality) }) else null,
                enabled = isUnlocked
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = quality.label,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (quality.requiredVipTier != VipTier.NONE) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (quality.requiredVipTier == VipTier.SVIP) {
                                MaterialTheme.colorScheme.tertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            }
                        ) {
                            Text(
                                text = quality.requiredVipTier.badgeText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (quality.requiredVipTier == VipTier.SVIP) {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (isUnlocked) {
                        quality.description
                    } else {
                        "需要${quality.requiredVipTier.label}解锁 · ${quality.description}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun FontSelectionDialog(
    selectedFontId: String?,
    importedFonts: List<FontItemInfo>,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var availableFonts by remember { mutableStateOf<List<FontItemInfo>>(emptyList()) }

    LaunchedEffect(importedFonts) {
        availableFonts = withContext(Dispatchers.IO) {
            CustomFontManager.getAvailableFonts(context)
        }
    }

    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    CustomFontManager.importFontFromUri(context, uri)
                }
                result.onSuccess { info ->
                    availableFonts = withContext(Dispatchers.IO) {
                        CustomFontManager.getAvailableFonts(context)
                    }
                    Toast.makeText(context, "已导入并应用字体: ${info.displayName}", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(context, "字体导入失败: ${err.message ?: "无效字体文件"}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val presetFonts = remember(availableFonts) {
        availableFonts.filter { it.source == FontSource.PRESET }
    }
    val customFonts = remember(availableFonts) {
        availableFonts.filter { it.source == FontSource.IMPORTED }
    }
    val selectedFontInfo by CustomFontManager.selectedFontInfoFlow.collectAsState()
    val weightBoost by CustomFontManager.weightBoostFlow.collectAsState()
    val canAdjustWeightBoost = remember(selectedFontInfo) {
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            selectedFontInfo?.inspection?.let { it.weightAxis != null && !it.isCollection } == true
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "选择应用字体",
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = { fontPickerLauncher.launch(arrayOf("*/*")) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("btn_import_custom_font")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.UploadFile,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("导入字体文件 (.ttf/.ttc/.otf/.otc)")
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    item(key = "system_default") {
                        FontOptionRow(
                            title = "系统默认",
                            subtitle = "使用系统与 Compose 默认字体排版",
                            isSelected = selectedFontId == null,
                            inspection = null,
                            onSelect = {
                                CustomFontManager.selectFont(context, null)
                                onDismiss()
                            }
                        )
                    }

                    if (presetFonts.isNotEmpty()) {
                        item(key = "header_preset") {
                            Text(
                                text = "预设字体 (${presetFonts.size})",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 6.dp, top = 8.dp, bottom = 2.dp)
                            )
                        }
                        items(presetFonts, key = { it.id }) { font ->
                            FontOptionRow(
                                title = font.displayName,
                                subtitle = font.subtitle ?: "预设字体",
                                isSelected = selectedFontId == font.id,
                                inspection = font.inspection,
                                onSelect = {
                                    CustomFontManager.selectFont(context, font.id)
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (customFonts.isNotEmpty()) {
                        item(key = "header_imported") {
                            Text(
                                text = "已导入字体 (${customFonts.size})",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 6.dp, top = 8.dp, bottom = 2.dp)
                            )
                        }
                        items(customFonts, key = { it.id }) { font ->
                            FontOptionRow(
                                title = font.displayName,
                                subtitle = font.subtitle ?: "已导入本地字体",
                                isSelected = selectedFontId == font.id,
                                inspection = font.inspection,
                                onSelect = {
                                    CustomFontManager.selectFont(context, font.id)
                                    onDismiss()
                                },
                                onDelete = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            CustomFontManager.deleteImportedFont(context, font.id)
                                        }
                                        availableFonts = withContext(Dispatchers.IO) {
                                            CustomFontManager.getAvailableFonts(context)
                                        }
                                    }
                                }
                            )
                        }
                    }

                    if (presetFonts.isEmpty() && customFonts.isEmpty()) {
                        item(key = "empty_font_hint") {
                            Text(
                                text = "点击上方按钮导入本地字体文件",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    }
                }

                if (canAdjustWeightBoost) {
                    VariableFontWeightBoostCard(
                        weightBoost = weightBoost,
                        onWeightBoostChange = { boost ->
                            CustomFontManager.setWeightBoost(context, boost)
                        }
                    )
                }
            }
        },
        confirmButton = {
            AdaptiveButtonGroup(
                buttons = listOf(
                    AdaptiveButtonSpec(
                        text = "完成",
                        onClick = onDismiss,
                        style = ExpressiveButtonStyle.TONAL
                    )
                )
            )
        }
    )
}

@Composable
private fun VariableFontWeightBoostCard(
    weightBoost: Int,
    onWeightBoostChange: (Int) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "常规字重补偿",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FontFeatureBadge(
                        text = if (weightBoost == 0) "默认 (+0)" else "+$weightBoost",
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                if (weightBoost > 0) {
                    Text(
                        text = "重置",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onWeightBoostChange(0) }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            AmeSlider(
                value = weightBoost.toFloat(),
                onValueChange = { raw ->
                    val stepped = (((raw / 10f) + 0.5f).toInt() * 10)
                        .coerceIn(0, CustomFontManager.MAX_WEIGHT_BOOST)
                    if (stepped != weightBoost) {
                        onWeightBoostChange(stepped)
                    }
                },
                valueRange = 0f..CustomFontManager.MAX_WEIGHT_BOOST.toFloat(),
                steps = (CustomFontManager.MAX_WEIGHT_BOOST / 10) - 1,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("slider_vf_weight_boost")
            )

            Text(
                text = "正文预览：那些难以言说的情感 (W400)",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "粗体锚定：夢浮橋-ユメノウキハシ- (W700)",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "仅加粗常规与中等字重，粗体保持不变",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun FontOptionRow(
    title: String,
    subtitle: String,
    isSelected: Boolean,
    inspection: Akari.NCM.player.core.font.FontInspectionResult?,
    onSelect: () -> Unit,
    onDelete: (() -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        } else {
            Color.Transparent
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onSelect)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(
                selected = isSelected,
                onClick = onSelect
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (inspection != null && (inspection.isVariableFont || inspection.isCff2)) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (inspection.isVariableFont) {
                            val wghtText = inspection.weightAxis?.let {
                                "可变字重 (VF) · wght ${it.minValue.toInt()}–${it.maxValue.toInt()}"
                            } ?: "可变字重 (VF)"
                            FontFeatureBadge(
                                text = wghtText,
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        if (inspection.isCff2) {
                            FontFeatureBadge(
                                text = "OpenType CFF2",
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                }
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "删除字体",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun FontFeatureBadge(
    text: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}
