package Akari.NCM.player.ui.screen

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.NcmUserPlaylist
import Akari.NCM.player.core.OnlinePlaylistTarget
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaylistSourceType
import Akari.NCM.player.core.VipTier
import Akari.NCM.player.data.AppUpdateManager
import Akari.NCM.player.data.AudioDownloadManager
import Akari.NCM.player.data.AutoDownloadTriggerResult
import Akari.NCM.player.data.CustomPlaylist
import Akari.NCM.player.data.DownloadQueueProgress
import Akari.NCM.player.data.DownloadStatus
import Akari.NCM.player.data.LyricsManager
import Akari.NCM.player.data.LocalFolderManager
import Akari.NCM.player.data.LocalScanFolderIssue
import Akari.NCM.player.data.NcmFileScanner
import Akari.NCM.player.data.PlayableMediaDTO
import Akari.NCM.player.data.PlaylistCategory
import Akari.NCM.player.data.PlaylistManager
import Akari.NCM.player.data.PlaylistSortMode
import Akari.NCM.player.data.SearchHistoryManager
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.data.UserSessionManager
import Akari.NCM.player.data.VideoCacheManager
import Akari.NCM.player.player.floating.FloatingLyricController
import Akari.NCM.player.player.video.PlayerDynamicBgController
import Akari.NCM.player.ui.mv.MvPlayerActivity
import Akari.NCM.player.player.AmePlayerEngine
import Akari.NCM.player.ui.component.AmeGlasmioBackdropContainer
import Akari.NCM.player.ui.component.AmeGlasmioBottomNavigationBar
import Akari.NCM.player.ui.component.AmeGlasmioCapsuleContainer
import Akari.NCM.player.ui.component.AmeGlasmioIconButton
import Akari.NCM.player.ui.component.AmeGlasmioNavRail
import Akari.NCM.player.ui.component.AmeGlasmioToolbarGroup
import Akari.NCM.player.ui.component.AdaptiveButtonGroup
import Akari.NCM.player.ui.component.AdaptiveButtonSpec
import Akari.NCM.player.ui.component.AddSongsToPlaylistDialog
import Akari.NCM.player.ui.component.AddToPlaylistDialog
import Akari.NCM.player.ui.component.DownloadQualitySelectionDialog
import Akari.NCM.player.ui.component.DownloadQueuePinnedBanner
import Akari.NCM.player.ui.component.DownloadQueueStatusSheet
import Akari.NCM.player.ui.component.PlaylistInfoEditDialog
import Akari.NCM.player.ui.component.PlaylistMenuBottomSheet
import Akari.NCM.player.ui.component.PlaylistSortBottomSheet
import Akari.NCM.player.ui.component.EmbedMetadataDialog
import Akari.NCM.player.ui.component.ExpressiveButtonStyle
import Akari.NCM.player.ui.component.PortraitPullDownDrawerOverlay
import Akari.NCM.player.ui.component.PredictiveBackEasing
import Akari.NCM.player.ui.component.SaltLandscapePlayQueueSheet
import Akari.NCM.player.ui.component.SaltPlayQueueView
import Akari.NCM.player.ui.component.SongActionBottomSheet
import Akari.NCM.player.ui.component.UpdateAvailableDialog
import Akari.NCM.player.ui.component.predictiveBackBackground
import Akari.NCM.player.ui.component.predictiveBackForeground
import Akari.NCM.player.ui.component.rememberPlayerCoverPalette
import Akari.NCM.player.ui.component.rememberPredictiveBackState
import Akari.NCM.player.ui.component.rememberPullDownDrawerState
import Akari.NCM.player.ui.theme.LocalGlasmioEnabled
import Akari.NCM.player.ui.theme.blend
import Akari.NCM.player.ui.theme.buildExpressiveColorScheme
import Akari.NCM.player.ui.theme.ensureContrast
import Akari.NCM.player.ui.theme.ensureContrastAcross
import Akari.NCM.player.ui.theme.extractSeedColorFromBitmap
import Akari.NCM.player.ui.theme.rememberIsDarkTheme
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import com.kyant.shapes.Capsule
import java.io.File
import java.io.FileOutputStream
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.media3.common.util.UnstableApi
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

enum class TopLevelScreen {
    PLAYER, LOG, WEB_LOGIN, SETTINGS, SEARCH, MAIN
}

@UnstableApi
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    playerEngine: AmePlayerEngine,
    openPlayerRequests: kotlinx.coroutines.flow.StateFlow<Int> = kotlinx.coroutines.flow.MutableStateFlow(0),
    openRecognitionRequests: kotlinx.coroutines.flow.StateFlow<Int> = kotlinx.coroutines.flow.MutableStateFlow(0),
    dynamicBgController: PlayerDynamicBgController? = null,
    floatingLyricController: FloatingLyricController? = null,
    videoCacheManager: VideoCacheManager? = null
) {
    val currentMedia by playerEngine.currentMedia.collectAsState()
    val isPlaying by playerEngine.isPlaying.collectAsState()
    val playlist by playerEngine.playlist.collectAsState()
    val currentIndex by playerEngine.currentIndex.collectAsState()
    val durationMs by playerEngine.durationMs.collectAsState()
    val infinitePlayMode by playerEngine.infinitePlayMode.collectAsState()
    val isFetchingRecommendations by playerEngine.isFetchingRecommendations.collectAsState()
    val openPlayerCount by openPlayerRequests.collectAsState()
    val openRecognitionCount by openRecognitionRequests.collectAsState()

    var showPlayerScreen by remember { mutableStateOf(false) }
    var showQueueBottomSheet by remember { mutableStateOf(false) }
    var showSettingsScreen by remember { mutableStateOf(false) }
    var showLogScreen by remember { mutableStateOf(false) }
    var showWebLoginScreen by remember { mutableStateOf(false) }
    var showSearchScreen by remember { mutableStateOf(false) }
    var isSearchInputInProgress by remember { mutableStateOf(false) }
    var isSyncingCloudLibrary by remember { mutableStateOf(false) }
    var createAsCloudPlaylist by remember { mutableStateOf(false) }
    var createAsPrivateCloudPlaylist by remember { mutableStateOf(false) }
    var isCreatingCloudPlaylist by remember { mutableStateOf(false) }
    var showProfileEditDialog by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableIntStateOf(0) } // 0: User Homepage, 1: 我的 (Profile & Playlists)
    var selectedPlaylistForDetail by remember { mutableStateOf<CustomPlaylist?>(null) }
    var selectedOnlinePlaylist by remember { mutableStateOf<OnlinePlaylistTarget?>(null) }
    var songToAddToPlaylist by remember { mutableStateOf<PlayableMedia?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var homepageRefreshTrigger by remember { mutableIntStateOf(0) }
    
    // 歌曲操作弹窗状态
    var actionMedia by remember { mutableStateOf<PlayableMedia?>(null) }
    var actionPlaylistContext by remember { mutableStateOf<CustomPlaylist?>(null) }
    var actionRemoveCallback by remember { mutableStateOf<(() -> Unit)?>(null) }

    // 歌单管理与下载队列弹窗状态
    var showPlaylistMenuSheet by remember { mutableStateOf(false) }
    var showPlaylistEditDialog by remember { mutableStateOf(false) }
    var isSavingPlaylistInfo by remember { mutableStateOf(false) }
    var showPlaylistSortSheet by remember { mutableStateOf(false) }
    var showDownloadQueueSheet by remember { mutableStateOf(false) }
    var showCloudDriveScreen by remember { mutableStateOf(false) }
    var showMainCloudUploadQueue by remember { mutableStateOf(false) }
    var wikiTargetMedia by remember { mutableStateOf<PlayableMedia?>(null) }
    var commentTargetMedia by remember { mutableStateOf<PlayableMedia?>(null) }

    LaunchedEffect(openPlayerCount) {
        if (openPlayerCount > 0 && currentMedia != null) {
            showSettingsScreen = false
            showLogScreen = false
            showWebLoginScreen = false
            showSearchScreen = false
            showPlayerScreen = true
        }
    }

    LaunchedEffect(openRecognitionCount) {
        if (openRecognitionCount > 0) {
            showSettingsScreen = false
            showLogScreen = false
            showWebLoginScreen = false
            showPlayerScreen = false
            showCloudDriveScreen = false
            showQueueBottomSheet = false
            showSearchScreen = true
        }
    }

    // AOSP 预见性返回手势状态：按优先级响应日志页、网页登录页、设置页、搜索页、播放页、音乐云盘、在线歌单详情页与本地歌单详情页
    val logBackState = rememberPredictiveBackState(enabled = showLogScreen) {
        showLogScreen = false
    }

    val webLoginBackState = rememberPredictiveBackState(enabled = showWebLoginScreen && !showLogScreen) {
        showWebLoginScreen = false
    }

    val settingsBackState = rememberPredictiveBackState(enabled = showSettingsScreen && !showLogScreen && !showWebLoginScreen) {
        showSettingsScreen = false
    }

    val searchBackState = rememberPredictiveBackState(enabled = showSearchScreen && !showQueueBottomSheet && !showPlayerScreen && !showCloudDriveScreen && !showSettingsScreen && !showLogScreen && !showWebLoginScreen) {
        showSearchScreen = false
    }

    val playerBackState = rememberPredictiveBackState(
        enabled = showPlayerScreen && !showSettingsScreen && !showLogScreen && !showWebLoginScreen
    ) {
        showPlayerScreen = false
    }

    val cloudDriveBackState = rememberPredictiveBackState(
        enabled = showCloudDriveScreen && !showPlayerScreen && !showSettingsScreen && !showLogScreen && !showWebLoginScreen
    ) {
        showCloudDriveScreen = false
    }

    val onlinePlaylistBackState = rememberPredictiveBackState(
        enabled = selectedOnlinePlaylist != null && selectedTab == 0 && !showPlayerScreen && !showCloudDriveScreen && !showSettingsScreen && !showSearchScreen && !showLogScreen && !showWebLoginScreen
    ) {
        selectedOnlinePlaylist = null
    }

    val playlistDetailBackState = rememberPredictiveBackState(
        enabled = selectedPlaylistForDetail != null && selectedTab == 1 && !showPlayerScreen && !showCloudDriveScreen && !showSettingsScreen && !showSearchScreen && !showLogScreen && !showWebLoginScreen
    ) {
        selectedPlaylistForDetail = null
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            playerEngine.syncIslandState()
        }
    }

    LaunchedEffect(isPlaying) {
        if (isPlaying && ThemePrefs.liveIslandEnabled &&
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
        ) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                runCatching {
                    notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }

    val sessionManager = remember { UserSessionManager(context) }
    val playlistManager = remember { PlaylistManager(context) }
    val ncmApi = remember { NcmApi(sessionManager) }
    val searchHistoryManager = remember { SearchHistoryManager(context) }
    val localFolderManager = remember { LocalFolderManager(context, sessionManager, playlistManager, ncmApi) }
    val audioDownloadManager = remember { AudioDownloadManager(context, ncmApi, sessionManager, playlistManager) }
    val cloudUploadManager = remember { Akari.NCM.player.data.cloud.CloudUploadManager(context, ncmApi) }
    var pendingDownloadSong by remember { mutableStateOf<PlayableMedia.Online?>(null) }
    var mediaToEmbedMetadata by remember { mutableStateOf<PlayableMedia.LocalNcm?>(null) }
    var localMatchFailureIssues by remember { mutableStateOf<List<LocalScanFolderIssue>>(emptyList()) }
    var latestScanBlockedSongIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var latestScanHasIssues by remember { mutableStateOf(false) }

    LaunchedEffect(playlistManager) {
        playerEngine.localTrackMatcher = { online ->
            playlistManager.findLocalMatch(online) ?: online
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val scanReport = localFolderManager.scanAllFolders()
            if (sessionManager.isLoggedIn()) {
                runCatching { ncmApi.getUserProfile() }
            }
            playlistManager.syncAllCloudPlaylistsSilently(ncmApi, sessionManager)
            val downloadReport = audioDownloadManager.triggerAutoDownloadForEligiblePlaylistsDetailed(
                blockedSongIds = scanReport.preservedFailedSongIds,
                hasLocalScanIssues = scanReport.hasIssues
            )
            val mergedIssues = LocalFolderManager.mergeFolderIssues(
                scanReport.folderIssues,
                downloadReport.unmatchedLocalIssues
            )
            withContext(Dispatchers.Main) {
                latestScanBlockedSongIds = scanReport.preservedFailedSongIds
                latestScanHasIssues = scanReport.hasIssues
                if (mergedIssues.isNotEmpty()) {
                    localMatchFailureIssues = mergedIssues
                }
            }
        }
    }
    val customPlaylists by playlistManager.playlists.collectAsState()
    val favoriteSongIds by playlistManager.favoriteSongIds.collectAsState()
    val downloadQueueProgress by audioDownloadManager.queueProgress.collectAsState()
    val activeDownloadTasksMap by audioDownloadManager.activeTasks.collectAsState()
    val downloadedTracksList by audioDownloadManager.downloadedTracks.collectAsState()
    val autoDownloadOnFavoriteEnabled by sessionManager.autoDownloadOnFavoriteState.collectAsState()
    val autoDownloadWifiOnlyEnabled by sessionManager.autoDownloadWifiOnlyState.collectAsState()
    val showMatchStatusPreference by ThemePrefs.showMatchStatusFlow.collectAsState()
    var matchFilterMode by remember { mutableStateOf(0) } // 0: 全部, 1: 仅已匹配, 2: 仅未匹配
    LaunchedEffect(showMatchStatusPreference) {
        if (!showMatchStatusPreference) {
            matchFilterMode = 0
        }
    }
    val apiBaseUrl by sessionManager.apiBaseUrlState.collectAsState()
    val sessionCookie by sessionManager.cookieState.collectAsState()
    val hasApi = apiBaseUrl.isNotBlank()
    val isLoggedIn = sessionCookie.contains("MUSIC_U") || sessionCookie.isNotBlank()

    LaunchedEffect(sessionCookie) {
        Akari.NCM.player.api.NcmWikiCommentApi.clearWikiCache()
        if (!isLoggedIn) {
            cloudUploadManager.clearAll()
            showCloudDriveScreen = false
            showMainCloudUploadQueue = false
        }
    }

    LaunchedEffect(hasApi) {
        if (!hasApi && selectedTab == 0) {
            selectedTab = 1
        }
    }

    val triggerFullCloudSync: () -> Unit = {
        if (!isSyncingCloudLibrary && hasApi && isLoggedIn) {
            isSyncingCloudLibrary = true
            Toast.makeText(context, "正在同步账户内的歌单与专辑...", Toast.LENGTH_SHORT).show()
            scope.launch(Dispatchers.IO) {
                try {
                    playlistManager.syncAllCloudPlaylistsSilently(ncmApi, sessionManager)
                    val downloadReport = audioDownloadManager.triggerAutoDownloadForEligiblePlaylistsDetailed(
                        blockedSongIds = latestScanBlockedSongIds,
                        hasLocalScanIssues = latestScanHasIssues
                    )
                    withContext(Dispatchers.Main) {
                        if (downloadReport.unmatchedLocalIssues.isNotEmpty()) {
                            localMatchFailureIssues = LocalFolderManager.mergeFolderIssues(
                                localMatchFailureIssues,
                                downloadReport.unmatchedLocalIssues
                            )
                        }
                        Toast.makeText(context, "云端歌单与专辑同步完成", Toast.LENGTH_SHORT).show()
                    }
                } finally {
                    withContext(Dispatchers.Main) {
                        isSyncingCloudLibrary = false
                    }
                }
            }
        }
    }

    // 重新同步单一云端歌单/专辑逻辑 (或重新扫描本地文件夹)
    val reSyncPlaylist: (CustomPlaylist) -> Unit = { target ->
        val ncmId = target.ncmPlaylistId
        val albumId = target.ncmAlbumId
        if (target.isCloudAlbum && albumId != null && albumId > 0L) {
            scope.launch(Dispatchers.IO) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "正在重新同步专辑《${target.name}》...", Toast.LENGTH_SHORT).show()
                }
                val tracks = ncmApi.getAlbumTracks(albumId)
                val updated = playlistManager.saveOrUpdateSyncedAlbum(
                    ncmAlbumId = albumId,
                    name = target.name,
                    coverImgUrl = target.coverImgUrl,
                    songs = tracks
                )
                val downloadReport = audioDownloadManager.autoDownloadPlaylist(
                    updated,
                    forceManual = false,
                    blockedSongIds = latestScanBlockedSongIds,
                    hasLocalScanIssues = latestScanHasIssues
                )
                withContext(Dispatchers.Main) {
                    if (downloadReport.unmatchedLocalIssues.isNotEmpty()) {
                        localMatchFailureIssues = LocalFolderManager.mergeFolderIssues(
                            localMatchFailureIssues,
                            downloadReport.unmatchedLocalIssues
                        )
                    }
                    if (selectedPlaylistForDetail?.id == target.id) {
                        selectedPlaylistForDetail = updated
                    }
                    Toast.makeText(context, "专辑《${target.name}》更新成功 (${tracks.size} 首)", Toast.LENGTH_SHORT).show()
                }
            }
        } else if (ncmId != null) {
            scope.launch(Dispatchers.IO) {
                if (ncmId == PlaylistManager.LOCAL_FOLDER_PLAYLIST_ID) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "正在重新扫描《${target.name}》...", Toast.LENGTH_SHORT).show()
                    }
                    val scanReport = localFolderManager.scanAllFolders()
                    withContext(Dispatchers.Main) {
                        latestScanBlockedSongIds = scanReport.preservedFailedSongIds
                        latestScanHasIssues = scanReport.hasIssues
                        if (scanReport.folderIssues.isNotEmpty()) {
                            localMatchFailureIssues = scanReport.folderIssues
                        }
                        val updated = playlistManager.playlists.value.find { it.id == target.id }
                        if (selectedPlaylistForDetail?.id == target.id) {
                            selectedPlaylistForDetail = updated
                        }
                        val tracksSize = updated?.songs?.size ?: 0
                        Toast.makeText(context, "本地文件夹扫描完成 (${tracksSize} 首)", Toast.LENGTH_SHORT).show()
                    }
                } else if (ncmId == PlaylistManager.DOWNLOADED_PLAYLIST_ID) {
                    withContext(Dispatchers.Main) {
                        val count = audioDownloadManager.downloadedTracks.value.size
                        Toast.makeText(context, "已下载音乐共 $count 首", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "正在重新同步《${target.name}》...", Toast.LENGTH_SHORT).show()
                    }
                    val tracks = ncmApi.getPlaylistTracks(ncmId, target.songs.size)
                    val updated = playlistManager.saveOrUpdateSyncedPlaylist(
                        ncmPlaylistId = ncmId,
                        name = target.name,
                        coverImgUrl = target.coverImgUrl,
                        songs = tracks,
                        category = target.resolvedCategory
                    )
                    playlistManager.syncCloudFavorites(ncmApi, sessionManager)
                    val downloadReport = audioDownloadManager.autoDownloadPlaylist(
                        updated,
                        forceManual = false,
                        blockedSongIds = latestScanBlockedSongIds,
                        hasLocalScanIssues = latestScanHasIssues
                    )
                    withContext(Dispatchers.Main) {
                        if (downloadReport.unmatchedLocalIssues.isNotEmpty()) {
                            localMatchFailureIssues = LocalFolderManager.mergeFolderIssues(
                                localMatchFailureIssues,
                                downloadReport.unmatchedLocalIssues
                            )
                        }
                        if (selectedPlaylistForDetail?.id == target.id) {
                            selectedPlaylistForDetail = updated
                        }
                        Toast.makeText(context, "歌单《${target.name}》更新成功 (${tracks.size} 首)", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    val triggerManualPlaylistDownload: (CustomPlaylist) -> Unit = { target ->
        if (!hasApi) {
            Toast.makeText(context, "未配置 API，无法下载云端音频", Toast.LENGTH_SHORT).show()
        } else {
            val result = audioDownloadManager.autoDownloadPlaylist(target, forceManual = true)
            val msg = when {
                result.enqueuedCount > 0 -> "已开始下载 ${result.enqueuedCount} 首未下载歌曲"
                result.skippedInProgress > 0 -> "未下载歌曲已在下载队列中"
                result.skippedDownloaded > 0 -> "当前歌单歌曲均已下载"
                else -> "当前歌单没有可下载的在线歌曲"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    val topLevelScreen = when {
        showPlayerScreen -> TopLevelScreen.PLAYER
        showLogScreen -> TopLevelScreen.LOG
        showWebLoginScreen -> TopLevelScreen.WEB_LOGIN
        showSettingsScreen -> TopLevelScreen.SETTINGS
        showSearchScreen -> TopLevelScreen.SEARCH
        else -> TopLevelScreen.MAIN
    }

    val isTopBackActive = (showPlayerScreen && !showSearchScreen && playerBackState.isVisibleInBackground) ||
        (showSettingsScreen && !showLogScreen && !showWebLoginScreen && settingsBackState.isVisibleInBackground) ||
        (showSearchScreen && !showPlayerScreen && searchBackState.isVisibleInBackground)
    val activeTopBackProgress = when {
        showSettingsScreen -> settingsBackState.progress
        showPlayerScreen -> playerBackState.progress
        else -> searchBackState.progress
    }
    val activeTopBackEdge = when {
        showSettingsScreen -> settingsBackState.swipeEdge
        showPlayerScreen -> playerBackState.swipeEdge
        else -> searchBackState.swipeEdge
    }

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
        configuration.screenWidthDp > configuration.screenHeightDp
    val (queueActiveTrack, queuePalette, queueBlurCoverBg) = rememberPlayerCoverPalette(currentMedia)
    val mainQueueDrawerState = rememberPullDownDrawerState(
        isOpen = showQueueBottomSheet,
        isLandscape = isLandscape,
        backEnabled = showQueueBottomSheet && !showPlayerScreen && !showSettingsScreen && !showLogScreen && !showWebLoginScreen,
        label = "MainQueueParallax",
        onDismiss = { showQueueBottomSheet = false }
    )
    val mainQueueDensity = LocalDensity.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (topLevelScreen != TopLevelScreen.MAIN && isTopBackActive) {
                        Modifier.predictiveBackBackground(
                            progress = activeTopBackProgress,
                            swipeEdge = activeTopBackEdge
                        )
                    } else if (!isLandscape && mainQueueDrawerState.effectiveProgress > 0f) {
                        val p = mainQueueDrawerState.effectiveProgress
                        Modifier
                            .graphicsLayer {
                                val scale = 1.0f + (0.92f - 1.0f) * p
                                val translateY = with(mainQueueDensity) { (-32.dp.toPx()) * p }
                                val alphaVal = 1.0f + (0.45f - 1.0f) * p
                                scaleX = scale
                                scaleY = scale
                                translationY = translateY
                                alpha = alphaVal
                            }
                            .clip(RoundedCornerShape(24.dp * p))
                    } else {
                        Modifier
                    }
                )
        ) {
                val adaptiveInfo = androidx.compose.material3.adaptive.currentWindowAdaptiveInfo()
                val useNavRail = with(adaptiveInfo.windowSizeClass) {
                    windowHeightSizeClass == androidx.window.core.layout.WindowHeightSizeClass.COMPACT ||
                        windowWidthSizeClass == androidx.window.core.layout.WindowWidthSizeClass.EXPANDED ||
                        windowWidthSizeClass == androidx.window.core.layout.WindowWidthSizeClass.MEDIUM
                }

                val isGlasmioActive = LocalGlasmioEnabled.current && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

                AmeGlasmioBackdropContainer(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                    sampledContent = {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                ) {
                    if (useNavRail && !isGlasmioActive) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.background,
                            modifier = Modifier.testTag("main_nav_rail")
                        ) {
                            Spacer(modifier = Modifier.height(12.dp))
                            if (hasApi) {
                                NavigationRailItem(
                                    selected = selectedTab == 0,
                                    onClick = {
                                        if (selectedTab == 0 && selectedOnlinePlaylist != null) {
                                            selectedOnlinePlaylist = null
                                        }
                                        selectedTab = 0
                                        selectedPlaylistForDetail = null
                                    },
                                    icon = {
                                        Icon(Icons.Rounded.Home, contentDescription = "用户首页")
                                    },
                                    label = null,
                                    alwaysShowLabel = false,
                                    modifier = Modifier.testTag("nav_tab_home")
                                )
                            }
                            NavigationRailItem(
                                selected = selectedTab == 1,
                                onClick = {
                                    selectedTab = 1
                                },
                                icon = {
                                    Icon(Icons.Rounded.Person, contentDescription = "我的")
                                },
                                label = null,
                                alwaysShowLabel = false,
                                modifier = Modifier.testTag("nav_tab_playlists")
                            )
                        }
                    } else if (useNavRail && isGlasmioActive) {
                        Spacer(modifier = Modifier.width(82.dp))
                    }

                    Scaffold(
                        modifier = Modifier.weight(1f),
                        containerColor = MaterialTheme.colorScheme.background,
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        bottomBar = {
                            // 仅保留图标的紧凑底部页面切换栏，背景色无缝延伸至屏幕最底端（消除导航手势区色块断开/留白）
                            if (!useNavRail && !isGlasmioActive) {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    tonalElevation = 2.dp,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    NavigationBar(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .windowInsetsPadding(WindowInsets.navigationBars)
                                            .height(52.dp)
                                            .testTag("main_bottom_nav_bar"),
                                        containerColor = Color.Transparent,
                                        tonalElevation = 0.dp,
                                        windowInsets = WindowInsets(0, 0, 0, 0)
                                    ) {
                                        if (hasApi) {
                                            NavigationBarItem(
                                                selected = selectedTab == 0,
                                                onClick = {
                                                    if (selectedTab == 0 && selectedOnlinePlaylist != null) {
                                                        selectedOnlinePlaylist = null
                                                    }
                                                    selectedTab = 0
                                                    selectedPlaylistForDetail = null
                                                },
                                                icon = {
                                                    Icon(Icons.Rounded.Home, contentDescription = "用户首页")
                                                },
                                                label = null,
                                                alwaysShowLabel = false,
                                                modifier = Modifier.testTag("nav_tab_home")
                                            )
                                        }
                                        NavigationBarItem(
                                            selected = selectedTab == 1,
                                            onClick = {
                                                selectedTab = 1
                                            },
                                            icon = {
                                                Icon(Icons.Rounded.Person, contentDescription = "我的")
                                            },
                                            label = null,
                                            alwaysShowLabel = false,
                                            modifier = Modifier.testTag("nav_tab_playlists")
                                        )
                                    }
                                }
                            }
                        }
                    ) { padding ->
                        Box(
                            modifier = Modifier
                                .padding(padding)
                                .fillMaxSize()
                        ) {
                            AnimatedContent(
                                targetState = selectedTab,
                                transitionSpec = {
                                    fadeIn(animationSpec = tween(300)) togetherWith fadeOut(animationSpec = tween(300))
                                },
                                label = "TabTransition",
                                modifier = Modifier.fillMaxSize()
                            ) { tab ->
                                when (tab) {
                                    0 -> {
                                        // User Homepage Tab (支持在线歌单/每日推荐/专辑详情页预见性返回透出底层主页)
                                        Box(modifier = Modifier.fillMaxSize()) {
                                            if (selectedOnlinePlaylist != null && onlinePlaylistBackState.isVisibleInBackground) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .predictiveBackBackground(
                                                            progress = onlinePlaylistBackState.progress,
                                                            swipeEdge = onlinePlaylistBackState.swipeEdge
                                                        )
                                                ) {
                                                    Column(modifier = Modifier.fillMaxSize()) {
                                                        MainTopAppBar(
                                                            showRefresh = true,
                                                            onRefresh = { homepageRefreshTrigger++ },
                                                            onSearch = { showSearchScreen = true },
                                                            onSettings = { showSettingsScreen = true }
                                                        )
                                                        Box(
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .fillMaxWidth()
                                                        ) {
                                                            UserHomepageView(
                                                                ncmApi = ncmApi,
                                                                sessionManager = sessionManager,
                                                                refreshTrigger = homepageRefreshTrigger,
                                                                onPlaylistClick = { target: OnlinePlaylistTarget ->
                                                                    selectedOnlinePlaylist = target
                                                                },
                                                                onDailyRecommendClick = {
                                                                    selectedOnlinePlaylist = OnlinePlaylistTarget(
                                                                        id = -1L,
                                                                        title = "每日推荐",
                                                                        coverImgUrl = HomepageCache.firstSongCover ?: "",
                                                                        description = "根据你的音乐口味生成 · 每天 6:00 更新",
                                                                        isDailyRecommend = true
                                                                    )
                                                                },
                                                                onInfinitePlayClick = { mode, initialTracks, toastMsg ->
                                                                    playerEngine.startInfinitePlayback(mode, initialTracks)
                                                                    Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
                                                                },
                                                                applyNavBarBottomInset = useNavRail
                                                            )
                                                        }
                                                    }
                                                    val onlineScrimAlpha = 0.35f * (1f - PredictiveBackEasing.transform(onlinePlaylistBackState.progress.coerceIn(0f, 1f)))
                                                    if (onlineScrimAlpha > 0.005f) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxSize()
                                                                .background(Color.Black.copy(alpha = onlineScrimAlpha))
                                                        )
                                                    }
                                                }
                                            }

                                            AnimatedContent(
                                                targetState = selectedOnlinePlaylist,
                                                transitionSpec = {
                                                    if (targetState != null && initialState == null) {
                                                        slideInHorizontally(initialOffsetX = { it }, animationSpec = tween(300)) + fadeIn(animationSpec = tween(300)) togetherWith fadeOut(animationSpec = tween(300))
                                                    } else if (targetState == null && initialState != null) {
                                                        if (onlinePlaylistBackState.isDismissedByGesture) {
                                                            EnterTransition.None togetherWith ExitTransition.None
                                                        } else {
                                                            fadeIn(animationSpec = tween(300)) togetherWith slideOutHorizontally(targetOffsetX = { it }, animationSpec = tween(300)) + fadeOut(animationSpec = tween(300))
                                                        }
                                                    } else {
                                                        fadeIn(animationSpec = tween(300)) togetherWith fadeOut(animationSpec = tween(300))
                                                    }
                                                },
                                                label = "OnlinePlaylistDetailTransition",
                                                modifier = Modifier.fillMaxSize()
                                            ) { onlineTarget ->
                                                if (onlineTarget != null) {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .predictiveBackForeground(state = onlinePlaylistBackState, pullDownDp = 12f)
                                                            .background(MaterialTheme.colorScheme.background)
                                                    ) {
                                                        OnlinePlaylistDetailView(
                                                            target = onlineTarget,
                                                            ncmApi = ncmApi,
                                                            playlistManager = playlistManager,
                                                            playerEngine = playerEngine,
                                                            currentMedia = currentMedia,
                                                            isPlaying = isPlaying,
                                                            showMatchStatusPreference = showMatchStatusPreference,
                                                            extendUnderStatusBar = true,
                                                            applyNavBarBottomInset = useNavRail,
                                                            onBack = { selectedOnlinePlaylist = null },
                                                            onSongAction = { media, pContext ->
                                                                actionMedia = media
                                                                actionPlaylistContext = pContext
                                                                actionRemoveCallback = null
                                                            },
                                                            onOpenPlaylistTarget = { nextTarget ->
                                                                selectedOnlinePlaylist = nextTarget
                                                            }
                                                        )
                                                    }
                                                } else {
                                                    Column(modifier = Modifier.fillMaxSize()) {
                                                        MainTopAppBar(
                                                            showRefresh = true,
                                                            onRefresh = { homepageRefreshTrigger++ },
                                                            onSearch = { showSearchScreen = true },
                                                            onSettings = { showSettingsScreen = true }
                                                        )
                                                        Box(
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .fillMaxWidth()
                                                        ) {
                                                            UserHomepageView(
                                                                ncmApi = ncmApi,
                                                                sessionManager = sessionManager,
                                                                refreshTrigger = homepageRefreshTrigger,
                                                                onPlaylistClick = { target: OnlinePlaylistTarget ->
                                                                    selectedOnlinePlaylist = target
                                                                },
                                                                onDailyRecommendClick = {
                                                                    selectedOnlinePlaylist = OnlinePlaylistTarget(
                                                                        id = -1L,
                                                                        title = "每日推荐",
                                                                        coverImgUrl = HomepageCache.firstSongCover ?: "",
                                                                        description = "根据你的音乐口味生成 · 每天 6:00 更新",
                                                                        isDailyRecommend = true
                                                                    )
                                                                },
                                                                onInfinitePlayClick = { mode, initialTracks, toastMsg ->
                                                                    playerEngine.startInfinitePlayback(mode, initialTracks)
                                                                    Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
                                                                },
                                                                applyNavBarBottomInset = useNavRail
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    1 -> {
                                        // Custom Playlists Tab (支持歌单详情页预见性返回透出底层歌单列表)
                                        Box(modifier = Modifier.fillMaxSize()) {
                                            if (selectedPlaylistForDetail != null && playlistDetailBackState.isVisibleInBackground) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .predictiveBackBackground(
                                                            progress = playlistDetailBackState.progress,
                                                            swipeEdge = playlistDetailBackState.swipeEdge
                                                        )
                                                ) {
                                                    Column(modifier = Modifier.fillMaxSize()) {
                                                        MainTopAppBar(
                                                            onSearch = { showSearchScreen = true },
                                                            onSettings = { showSettingsScreen = true }
                                                        )
                                                        Box(
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .fillMaxWidth()
                                                        ) {
                                                            PlaylistsView(
                                                                playlists = customPlaylists,
                                                                playlistManager = playlistManager,
                                                                sessionManager = sessionManager,
                                                                isLoggedIn = isLoggedIn,
                                                                hasApi = hasApi,
                                                                downloadQueueProgress = downloadQueueProgress,
                                                                onSelectPlaylist = { selectedPlaylistForDetail = it },
                                                                onReSyncPlaylist = reSyncPlaylist,
                                                                onCreatePlaylist = { createAsCloudPlaylist = hasApi && isLoggedIn; createAsPrivateCloudPlaylist = false; showCreateDialog = true },
                                                                onSyncCloudPlaylists = triggerFullCloudSync,
                                                                onSyncPlaylistOrder = { orderedCloudIds ->
                                                                    if (hasApi && isLoggedIn && orderedCloudIds.size >= 2) {
                                                                        scope.launch {
                                                                            val syncResult = withContext(Dispatchers.IO) {
                                                                                ncmApi.updatePlaylistOrder(orderedCloudIds)
                                                                            }
                                                                            if (syncResult.isSuccess) {
                                                                                Toast.makeText(context, "歌单顺序已同步至云端", Toast.LENGTH_SHORT).show()
                                                                            } else {
                                                                                val errMsg = syncResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() } ?: "同步歌单顺序失败"
                                                                                Toast.makeText(context, "本地已排序，云端同步失败：$errMsg", Toast.LENGTH_SHORT).show()
                                                                            }
                                                                        }
                                                                    }
                                                                },
                                                                onOpenProfileEdit = { showProfileEditDialog = true },
                                                                onOpenLogin = { showWebLoginScreen = true },
                                                                onOpenCloudDrive = { showCloudDriveScreen = true },
                                                                applyNavBarBottomInset = useNavRail
                                                            )
                                                        }
                                                    }
                                                    val detailScrimAlpha = 0.35f * (1f - PredictiveBackEasing.transform(playlistDetailBackState.progress.coerceIn(0f, 1f)))
                                                    if (detailScrimAlpha > 0.005f) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxSize()
                                                                .background(Color.Black.copy(alpha = detailScrimAlpha))
                                                        )
                                                    }
                                                }
                                            }

                                            AnimatedContent(
                                                targetState = selectedPlaylistForDetail,
                                                transitionSpec = {
                                                    if (targetState != null && initialState == null) {
                                                        slideInHorizontally(initialOffsetX = { it }, animationSpec = tween(300)) + fadeIn(animationSpec = tween(300)) togetherWith fadeOut(animationSpec = tween(300))
                                                    } else if (targetState == null && initialState != null) {
                                                        if (playlistDetailBackState.isDismissedByGesture) {
                                                            EnterTransition.None togetherWith ExitTransition.None
                                                        } else {
                                                            fadeIn(animationSpec = tween(300)) togetherWith slideOutHorizontally(targetOffsetX = { it }, animationSpec = tween(300)) + fadeOut(animationSpec = tween(300))
                                                        }
                                                    } else {
                                                        fadeIn(animationSpec = tween(300)) togetherWith fadeOut(animationSpec = tween(300))
                                                    }
                                                },
                                                label = "PlaylistDetailTransition",
                                                modifier = Modifier.fillMaxSize()
                                            ) { currentDetail ->
                                                if (currentDetail != null) {
                                                    // Playlist Detail View
                                                    val currentPlaylist = customPlaylists.find { it.id == currentDetail.id } ?: currentDetail
                                                    val localPlaylistListState = rememberSaveable(currentPlaylist.id, saver = LazyListState.Saver) {
                                                        LazyListState()
                                                    }
                                                    val currentPlaylistSourceType by playerEngine.playlistSourceType.collectAsState()
                                                    val isCloudSyncedPlaylist = currentPlaylist.ncmPlaylistId != null &&
                                                        currentPlaylist.ncmPlaylistId != PlaylistManager.LOCAL_FOLDER_PLAYLIST_ID &&
                                                        currentPlaylist.ncmPlaylistId != PlaylistManager.DOWNLOADED_PLAYLIST_ID
                                                    val detailPlaylistSourceType = if (isCloudSyncedPlaylist) PlaylistSourceType.ONLINE else PlaylistSourceType.LOCAL
                                                    val isCurrentFromLocal = currentPlaylistSourceType == detailPlaylistSourceType
                                                    var inPlaylistSearchQuery by remember(currentPlaylist.id) { mutableStateOf("") }
                                                    var isPlaylistSearchActive by remember(currentPlaylist.id) { mutableStateOf(false) }

                                                    // 本地/云端同步歌单曲目长按多选与拖拽排序状态
                                                    var isTrackMultiSelectMode by remember(currentPlaylist.id) { mutableStateOf(false) }
                                                    var selectedTrackKeys by remember(currentPlaylist.id) { mutableStateOf<Set<String>>(emptySet()) }
                                                    var showBatchAddTracksDialog by remember(currentPlaylist.id) { mutableStateOf(false) }
                                                    var workingTracks by remember(currentPlaylist.id) {
                                                        mutableStateOf(buildReorderableTrackEntries(currentPlaylist.songs))
                                                    }
                                                    var draggedTrackKey by remember(currentPlaylist.id) { mutableStateOf<String?>(null) }
                                                    var draggedTrackPointerY by remember(currentPlaylist.id) { mutableFloatStateOf(0f) }
                                                    var draggedTrackStartPointerY by remember(currentPlaylist.id) { mutableFloatStateOf(0f) }
                                                    var draggedTrackGrabOffsetY by remember(currentPlaylist.id) { mutableFloatStateOf(0f) }
                                                    var isTrackDragVisualActive by remember(currentPlaylist.id) { mutableStateOf(false) }
                                                    var suppressNextTrackClick by remember(currentPlaylist.id) { mutableStateOf(false) }
                                                    val trackHaptic = LocalHapticFeedback.current
                                                    val trackDragDensity = LocalDensity.current
                                                    val trackDragSlopPx = with(trackDragDensity) { 6.dp.toPx() }
                                                    val trackAutoScrollEdgePx = with(trackDragDensity) { 88.dp.toPx() }
                                                    val trackAutoScrollMinSpeedPx = with(trackDragDensity) { 260.dp.toPx() }
                                                    val trackAutoScrollMaxSpeedPx = with(trackDragDensity) { 900.dp.toPx() }

                                                    fun trySwapDraggedTrack(activeKey: String) {
                                                        val currentIdx = workingTracks.indexOfFirst { it.stableKey == activeKey }
                                                        val visibleItems = localPlaylistListState.layoutInfo.visibleItemsInfo
                                                        val draggedInfo = visibleItems.firstOrNull { it.key == activeKey }
                                                        if (currentIdx < 0 || draggedInfo == null) return

                                                        val desiredTop = draggedTrackPointerY - draggedTrackGrabOffsetY
                                                        val draggedCenterY = desiredTop + draggedInfo.size / 2f
                                                        var swapped = false

                                                        if (currentIdx < workingTracks.lastIndex) {
                                                            val nextKey = workingTracks[currentIdx + 1].stableKey
                                                            val nextInfo = visibleItems.firstOrNull { it.key == nextKey }
                                                            if (nextInfo != null && draggedCenterY > nextInfo.offset + nextInfo.size / 2f) {
                                                                workingTracks = moveListItem(workingTracks, currentIdx, currentIdx + 1)
                                                                trackHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                swapped = true
                                                            }
                                                        }
                                                        if (!swapped && currentIdx > 0) {
                                                            val prevKey = workingTracks[currentIdx - 1].stableKey
                                                            val prevInfo = visibleItems.firstOrNull { it.key == prevKey }
                                                            if (prevInfo != null && draggedCenterY < prevInfo.offset + prevInfo.size / 2f) {
                                                                workingTracks = moveListItem(workingTracks, currentIdx, currentIdx - 1)
                                                                trackHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            }
                                                        }
                                                    }

                                                    LaunchedEffect(draggedTrackKey, isTrackDragVisualActive) {
                                                        val activeKey = draggedTrackKey ?: return@LaunchedEffect
                                                        if (!isTrackDragVisualActive) return@LaunchedEffect
                                                        var lastFrameNanos = 0L
                                                        while (isActive && draggedTrackKey == activeKey && isTrackDragVisualActive) {
                                                            val frameTimeNanos = withFrameNanos { it }
                                                            val dtSeconds = if (lastFrameNanos == 0L) {
                                                                0.016f
                                                            } else {
                                                                ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
                                                            }
                                                            lastFrameNanos = frameTimeNanos

                                                            val layoutInfo = localPlaylistListState.layoutInfo
                                                            val draggedInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == activeKey }
                                                            if (draggedInfo != null) {
                                                                val desiredTop = draggedTrackPointerY - draggedTrackGrabOffsetY
                                                                val speedPxPerSec = computeDragAutoScrollSpeed(
                                                                    itemTop = desiredTop,
                                                                    itemBottom = desiredTop + draggedInfo.size,
                                                                    viewportStart = layoutInfo.viewportStartOffset,
                                                                    viewportEnd = layoutInfo.viewportEndOffset,
                                                                    beforeContentPadding = layoutInfo.beforeContentPadding,
                                                                    afterContentPadding = layoutInfo.afterContentPadding,
                                                                    edgeThresholdPx = trackAutoScrollEdgePx,
                                                                    minSpeedPxPerSec = trackAutoScrollMinSpeedPx,
                                                                    maxSpeedPxPerSec = trackAutoScrollMaxSpeedPx
                                                                )
                                                                if (speedPxPerSec != 0f) {
                                                                    val consumed = localPlaylistListState.scrollBy(speedPxPerSec * dtSeconds)
                                                                    if (consumed != 0f) {
                                                                        trySwapDraggedTrack(activeKey)
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }

                                                    LaunchedEffect(currentPlaylist.id, currentPlaylist.songs) {
                                                        if (draggedTrackKey == null && workingTracks.map { it.song } != currentPlaylist.songs) {
                                                            val rebuilt = buildReorderableTrackEntries(currentPlaylist.songs)
                                                            workingTracks = rebuilt
                                                            val validKeys = rebuilt.map { it.stableKey }.toSet()
                                                            if (selectedTrackKeys.any { it !in validKeys }) {
                                                                selectedTrackKeys = selectedTrackKeys.intersect(validKeys)
                                                            }
                                                        }
                                                    }

                                                    val canDragReorderTracks = remember(
                                                        currentPlaylist,
                                                        hasApi,
                                                        isLoggedIn,
                                                        inPlaylistSearchQuery,
                                                        showMatchStatusPreference,
                                                        matchFilterMode
                                                    ) {
                                                        canReorderPlaylistTracks(
                                                            playlist = currentPlaylist,
                                                            hasApi = hasApi,
                                                            isLoggedIn = isLoggedIn,
                                                            inPlaylistSearchQuery = inPlaylistSearchQuery,
                                                            showMatchStatusPreference = showMatchStatusPreference,
                                                            matchFilterMode = matchFilterMode
                                                        )
                                                    }

                                                    val latestCommitReorderedTracks by rememberUpdatedState(newValue = {
                                                        val reorderedSongs = workingTracks.map { it.song }
                                                        val orderChanged = reorderedSongs != currentPlaylist.songs
                                                        draggedTrackKey = null
                                                        draggedTrackPointerY = 0f
                                                        draggedTrackStartPointerY = 0f
                                                        draggedTrackGrabOffsetY = 0f
                                                        isTrackDragVisualActive = false
                                                        if (orderChanged) {
                                                            val updated = playlistManager.reorderSongsInPlaylist(
                                                                playlistId = currentPlaylist.id,
                                                                orderedSongs = reorderedSongs,
                                                                persistAsync = true
                                                            )
                                                            if (updated != null) {
                                                                val cloudId = updated.ncmPlaylistId
                                                                if (updated.isCloudPlaylist && cloudId != null && cloudId > 0L && hasApi && isLoggedIn) {
                                                                    val trackIds = updated.songs.mapNotNull { it.id.toLongOrNull() }
                                                                    scope.launch {
                                                                        val orderResult = withContext(Dispatchers.IO) {
                                                                            ncmApi.updatePlaylistTrackOrder(cloudId, trackIds)
                                                                        }
                                                                        Toast.makeText(
                                                                            context,
                                                                            if (orderResult.isSuccess) "歌单排序已保存并同步云端" else "本地排序已保存（云端同步失败）",
                                                                            Toast.LENGTH_SHORT
                                                                        ).show()
                                                                    }
                                                                } else {
                                                                    Toast.makeText(context, "歌单排序已保存", Toast.LENGTH_SHORT).show()
                                                                }
                                                            }
                                                        }
                                                    })

                                                    val exitTrackMultiSelect = {
                                                        isTrackMultiSelectMode = false
                                                        selectedTrackKeys = emptySet()
                                                        draggedTrackKey = null
                                                        draggedTrackPointerY = 0f
                                                        draggedTrackStartPointerY = 0f
                                                        draggedTrackGrabOffsetY = 0f
                                                        isTrackDragVisualActive = false
                                                    }

                                                    BackHandler(enabled = isTrackMultiSelectMode) {
                                                        exitTrackMultiSelect()
                                                    }

                                                    val songMatchTriples = remember(workingTracks, inPlaylistSearchQuery, customPlaylists) {
                                                        val allTriples = workingTracks.map { entry ->
                                                            val media = entry.song.toPlayableMedia()
                                                            val localMatch = if (media is PlayableMedia.Online) playlistManager.findLocalMatch(media) else null
                                                            Triple(entry, entry.song, localMatch != null)
                                                        }
                                                        if (inPlaylistSearchQuery.isBlank()) {
                                                            allTriples
                                                        } else {
                                                            val q = inPlaylistSearchQuery.trim().lowercase()
                                                            allTriples.filter { (_, songDto, _) ->
                                                                songDto.title.lowercase().contains(q) ||
                                                                songDto.artist.lowercase().contains(q) ||
                                                                songDto.album.lowercase().contains(q)
                                                            }
                                                        }
                                                    }
                                                    val matchedCount = remember(songMatchTriples) { songMatchTriples.count { it.third } }
                                                    val unmatchedCount = remember(songMatchTriples) { songMatchTriples.size - matchedCount }

                                                    val displayedSongs = remember(songMatchTriples, matchFilterMode, showMatchStatusPreference) {
                                                        if (!showMatchStatusPreference || matchFilterMode == 0) {
                                                            songMatchTriples
                                                        } else if (matchFilterMode == 1) {
                                                            songMatchTriples.filter { it.third }
                                                        } else {
                                                            songMatchTriples.filter { !it.third }
                                                        }
                                                    }

                                                    val curMedia = currentMedia
                                                    val isCurrentMediaInThisLocalPlaylist = remember(currentPlaylist.songs, curMedia, isCurrentFromLocal) {
                                                        isCurrentFromLocal && curMedia != null && currentPlaylist.songs.any { songDto ->
                                                            val m = songDto.toPlayableMedia()
                                                            m.id == curMedia.id || (curMedia is PlayableMedia.LocalNcm && songDto.uri != null && songDto.uri == curMedia.uri)
                                                        }
                                                    }
                                                    val localDetailStatusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                                                    val localDetailNavBarBottom = if (useNavRail) {
                                                        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                                                    } else {
                                                        0.dp
                                                    }
                                                    val showPinnedDownloadBanner = currentPlaylist.ncmPlaylistId == PlaylistManager.DOWNLOADED_PLAYLIST_ID && downloadQueueProgress.hasAnyTasks
                                                    val localHeaderItemCount = 3 + if (showPinnedDownloadBanner) 1 else 0

                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .testTag("local_playlist_detail_root")
                                                            .predictiveBackForeground(state = playlistDetailBackState, pullDownDp = 12f)
                                                            .background(MaterialTheme.colorScheme.background)
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxSize()
                                                                .wrapContentWidth(androidx.compose.ui.Alignment.CenterHorizontally)
                                                                .widthIn(max = 840.dp)
                                                        ) {
                                                            LazyColumn(
                                                                state = localPlaylistListState,
                                                                userScrollEnabled = draggedTrackKey == null,
                                                                modifier = Modifier
                                                                    .fillMaxSize()
                                                                    .then(
                                                                        if (canDragReorderTracks) {
                                                                            Modifier.pointerInput(currentPlaylist.id, true) {
                                                                                detectDragGesturesAfterLongPress(
                                                                                    onDragStart = { startOffset ->
                                                                                        val layoutInfo = localPlaylistListState.layoutInfo
                                                                                        val touchYInList = startOffset.y + layoutInfo.viewportStartOffset
                                                                                        val hitInfo = layoutInfo.visibleItemsInfo.firstOrNull { info ->
                                                                                            touchYInList >= info.offset && touchYInList <= info.offset + info.size
                                                                                        }
                                                                                        val hitKey = hitInfo?.key as? String
                                                                                        val hitEntry = if (hitKey != null) {
                                                                                            workingTracks.firstOrNull { it.stableKey == hitKey }
                                                                                        } else null
                                                                                        if (hitInfo != null && hitEntry != null) {
                                                                                            trackHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                                            suppressNextTrackClick = true
                                                                                            val alreadyInMultiSelect = isTrackMultiSelectMode
                                                                                            if (!alreadyInMultiSelect) {
                                                                                                isTrackMultiSelectMode = true
                                                                                                selectedTrackKeys = selectedTrackKeys + hitEntry.stableKey
                                                                                            }
                                                                                            draggedTrackKey = hitEntry.stableKey
                                                                                            draggedTrackPointerY = touchYInList
                                                                                            draggedTrackStartPointerY = touchYInList
                                                                                            draggedTrackGrabOffsetY = touchYInList - hitInfo.offset
                                                                                            isTrackDragVisualActive = alreadyInMultiSelect
                                                                                        }
                                                                                    },
                                                                                    onDrag = { change, _ ->
                                                                                        val activeKey = draggedTrackKey ?: return@detectDragGesturesAfterLongPress
                                                                                        change.consume()
                                                                                        val touchYInList = change.position.y + localPlaylistListState.layoutInfo.viewportStartOffset
                                                                                        draggedTrackPointerY = touchYInList
                                                                                        if (!isTrackDragVisualActive && kotlin.math.abs(touchYInList - draggedTrackStartPointerY) > trackDragSlopPx) {
                                                                                            isTrackDragVisualActive = true
                                                                                        }
                                                                                        if (!isTrackDragVisualActive) return@detectDragGesturesAfterLongPress
                                                                                        trySwapDraggedTrack(activeKey)
                                                                                    },
                                                                                    onDragEnd = {
                                                                                        if (draggedTrackKey != null) {
                                                                                            latestCommitReorderedTracks()
                                                                                        }
                                                                                        scope.launch {
                                                                                            withFrameNanos { }
                                                                                            suppressNextTrackClick = false
                                                                                        }
                                                                                    },
                                                                                    onDragCancel = {
                                                                                        if (draggedTrackKey != null) {
                                                                                            latestCommitReorderedTracks()
                                                                                        }
                                                                                        scope.launch {
                                                                                            withFrameNanos { }
                                                                                            suppressNextTrackClick = false
                                                                                        }
                                                                                    }
                                                                                )
                                                                            }
                                                                        } else {
                                                                            Modifier
                                                                        }
                                                                    ),
                                                                contentPadding = PaddingValues(
                                                                    top = localDetailStatusBarTop,
                                                                    bottom = localDetailNavBarBottom + 96.dp
                                                                )
                                                            ) {
                                                                item(key = "local_top_bar") {
                                                                    Row(
                                                                        modifier = Modifier
                                                                            .fillMaxWidth()
                                                                            .padding(horizontal = 16.dp, vertical = 8.dp),
                                                                        verticalAlignment = Alignment.CenterVertically
                                                                    ) {
                                                                        IconButton(onClick = {
                                                                            if (isTrackMultiSelectMode) {
                                                                                exitTrackMultiSelect()
                                                                            } else {
                                                                                selectedPlaylistForDetail = null
                                                                            }
                                                                        }) {
                                                                            Icon(
                                                                                if (isTrackMultiSelectMode) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.ArrowBack,
                                                                                contentDescription = if (isTrackMultiSelectMode) "退出多选" else "返回",
                                                                                tint = MaterialTheme.colorScheme.onSurface
                                                                            )
                                                                        }
                                                                        Column(
                                                                            modifier = Modifier
                                                                                .weight(1f)
                                                                                .padding(horizontal = 8.dp)
                                                                        ) {
                                                                            Text(
                                                                                currentPlaylist.name,
                                                                                style = MaterialTheme.typography.titleLarge,
                                                                                fontWeight = FontWeight.Bold,
                                                                                color = MaterialTheme.colorScheme.onSurface,
                                                                                maxLines = 1,
                                                                                overflow = TextOverflow.Ellipsis
                                                                            )
                                                                            Spacer(modifier = Modifier.height(2.dp))
                                                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                                                Text(
                                                                                    "${currentPlaylist.songs.size} songs",
                                                                                    style = MaterialTheme.typography.bodyMedium,
                                                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                                )
                                                                                if (currentPlaylist.ncmPlaylistId == PlaylistManager.DOWNLOADED_PLAYLIST_ID) {
                                                                                    Spacer(modifier = Modifier.width(8.dp))
                                                                                    Surface(
                                                                                        shape = RoundedCornerShape(4.dp),
                                                                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                                                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                                                                    ) {
                                                                                        Text(
                                                                                            text = "离线",
                                                                                            fontSize = 10.sp,
                                                                                            fontWeight = FontWeight.Medium,
                                                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                                                        )
                                                                                    }
                                                                                } else if (currentPlaylist.ncmPlaylistId != null &&
                                                                                    currentPlaylist.ncmPlaylistId != PlaylistManager.LOCAL_FOLDER_PLAYLIST_ID
                                                                                ) {
                                                                                    Spacer(modifier = Modifier.width(8.dp))
                                                                                    Surface(
                                                                                        shape = RoundedCornerShape(4.dp),
                                                                                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                                                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                                                                    ) {
                                                                                        Text(
                                                                                            text = "云端",
                                                                                            fontSize = 10.sp,
                                                                                            fontWeight = FontWeight.Medium,
                                                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                                                        )
                                                                                    }
                                                                                }
                                                                                if (currentPlaylist.isPrivate) {
                                                                                    Spacer(modifier = Modifier.width(6.dp))
                                                                                    Surface(
                                                                                        shape = RoundedCornerShape(4.dp),
                                                                                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.75f),
                                                                                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                                                                    ) {
                                                                                        Text(
                                                                                            text = "隐私",
                                                                                            fontSize = 10.sp,
                                                                                            fontWeight = FontWeight.Medium,
                                                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                                                        )
                                                                                    }
                                                                                }
                                                                            }
                                                                        }
                                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                                            if (currentPlaylist.ncmPlaylistId != null && hasApi && isLoggedIn) {
                                                                                IconButton(onClick = { reSyncPlaylist(currentPlaylist) }) {
                                                                                    Icon(
                                                                                        Icons.Rounded.Sync,
                                                                                        contentDescription = "重新同步",
                                                                                        tint = MaterialTheme.colorScheme.primary
                                                                                    )
                                                                                }
                                                                                Spacer(modifier = Modifier.width(4.dp))
                                                                            }
                                                                            if (currentPlaylist.songs.isNotEmpty()) {
                                                                                IconButton(onClick = {
                                                                                    isPlaylistSearchActive = !isPlaylistSearchActive
                                                                                    if (!isPlaylistSearchActive) inPlaylistSearchQuery = ""
                                                                                }) {
                                                                                    Icon(
                                                                                        if (isPlaylistSearchActive) Icons.Rounded.SearchOff else Icons.Rounded.Search,
                                                                                        contentDescription = "歌单内搜索",
                                                                                        tint = if (isPlaylistSearchActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                                                                    )
                                                                                }
                                                                            }
                                                                            if (!currentPlaylist.isSystemLocalPlaylist) {
                                                                                IconButton(
                                                                                    onClick = { showPlaylistMenuSheet = true },
                                                                                    modifier = Modifier.testTag("btn_playlist_more_menu")
                                                                                ) {
                                                                                    Icon(
                                                                                        Icons.Rounded.MoreVert,
                                                                                        contentDescription = "歌单更多操作",
                                                                                        tint = MaterialTheme.colorScheme.onSurface
                                                                                    )
                                                                                }
                                                                            }
                                                                        }
                                                                    }
                                                                }

                                                                // Search bar inside playlist (Animated)
                                                                item(key = "local_in_playlist_search") {
                                                                    androidx.compose.animation.AnimatedVisibility(
                                                                        visible = isPlaylistSearchActive,
                                                                        enter = expandVertically(tween(260, easing = FastOutSlowInEasing)) + fadeIn(tween(220)),
                                                                        exit = shrinkVertically(tween(220, easing = FastOutSlowInEasing)) + fadeOut(tween(180))
                                                                    ) {
                                                                        OutlinedTextField(
                                                                            value = inPlaylistSearchQuery,
                                                                            onValueChange = { inPlaylistSearchQuery = it },
                                                                            placeholder = {
                                                                                Text(
                                                                                    "在《${currentPlaylist.name}》中搜索歌曲/歌手/专辑...",
                                                                                    style = MaterialTheme.typography.bodyMedium,
                                                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                                )
                                                                            },
                                                                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                                                                            trailingIcon = {
                                                                                if (inPlaylistSearchQuery.isNotEmpty()) {
                                                                                    IconButton(onClick = { inPlaylistSearchQuery = "" }) {
                                                                                        Icon(Icons.Rounded.Close, contentDescription = "清空")
                                                                                    }
                                                                                }
                                                                            },
                                                                            singleLine = true,
                                                                            modifier = Modifier
                                                                                .fillMaxWidth()
                                                                                .padding(horizontal = 16.dp, vertical = 4.dp),
                                                                            shape = RoundedCornerShape(12.dp)
                                                                        )
                                                                    }
                                                                }

                                                                // Multi-select Action Bar OR Play All Action Row
                                                                item(key = "local_action_row") {
                                                                    val trackMultiSelectEasing = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
                                                                    AnimatedContent(
                                                                        targetState = isTrackMultiSelectMode,
                                                                        transitionSpec = {
                                                                            val enterOffset = if (targetState) { w: Int -> w / 4 } else { w: Int -> -w / 4 }
                                                                            val exitOffset = if (targetState) { w: Int -> -w / 4 } else { w: Int -> w / 4 }
                                                                            (slideInHorizontally(
                                                                                animationSpec = tween(320, easing = trackMultiSelectEasing),
                                                                                initialOffsetX = enterOffset
                                                                            ) + fadeIn(tween(280, easing = trackMultiSelectEasing))).togetherWith(
                                                                                slideOutHorizontally(
                                                                                    animationSpec = tween(280, easing = trackMultiSelectEasing),
                                                                                    targetOffsetX = exitOffset
                                                                                ) + fadeOut(tween(220, easing = trackMultiSelectEasing))
                                                                            ).using(
                                                                                SizeTransform(clip = false) { _, _ ->
                                                                                    tween(320, easing = trackMultiSelectEasing)
                                                                                }
                                                                            )
                                                                        },
                                                                        label = "LocalPlaylistMultiSelectActionBar"
                                                                    ) { inTrackMultiSelect ->
                                                                    if (inTrackMultiSelect) {
                                                                        TrackMultiSelectActionBar(
                                                                            selectedCount = selectedTrackKeys.size,
                                                                            totalCount = displayedSongs.size,
                                                                            onExit = {
                                                                                exitTrackMultiSelect()
                                                                            },
                                                                            onToggleSelectAll = {
                                                                                val allDisplayedKeys = displayedSongs.map { it.first.stableKey }.toSet()
                                                                                selectedTrackKeys = if (allDisplayedKeys.isNotEmpty() && selectedTrackKeys.containsAll(allDisplayedKeys)) {
                                                                                    emptySet()
                                                                                } else {
                                                                                    allDisplayedKeys
                                                                                }
                                                                            },
                                                                            onAddToPlaylist = {
                                                                                if (selectedTrackKeys.isNotEmpty()) {
                                                                                    showBatchAddTracksDialog = true
                                                                                }
                                                                            }
                                                                        )
                                                                    } else if (currentPlaylist.songs.isNotEmpty()) {
                                                                        Row(
                                                                            modifier = Modifier
                                                                                .fillMaxWidth()
                                                                                .horizontalScroll(rememberScrollState())
                                                                                .padding(horizontal = 16.dp, vertical = 6.dp),
                                                                            verticalAlignment = Alignment.CenterVertically
                                                                        ) {
                                                                            FilledTonalButton(
                                                                                onClick = {
                                                                                    val filteredSongs = if (inPlaylistSearchQuery.isBlank()) {
                                                                                        currentPlaylist.songs
                                                                                    } else {
                                                                                        val q = inPlaylistSearchQuery.trim().lowercase()
                                                                                        currentPlaylist.songs.filter {
                                                                                            it.title.lowercase().contains(q) ||
                                                                                            it.artist.lowercase().contains(q) ||
                                                                                            it.album.lowercase().contains(q)
                                                                                        }
                                                                                    }
                                                                                    val playableList = filteredSongs.map { dto ->
                                                                                        val m = dto.toPlayableMedia()
                                                                                        if (m is PlayableMedia.Online) {
                                                                                            playlistManager.findLocalMatch(m) ?: m
                                                                                        } else m
                                                                                    }
                                                                                    val startIndex = if (playerEngine.shuffleEnabled.value && playableList.size > 1) {
                                                                                        kotlin.random.Random.nextInt(playableList.size)
                                                                                    } else 0
                                                                                    playerEngine.loadPlaylist(playableList, startIndex, detailPlaylistSourceType)
                                                                                    playerEngine.play()
                                                                                },
                                                                                shapes = ButtonDefaults.shapes(),
                                                                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                                                                            ) {
                                                                                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                                                                                Spacer(modifier = Modifier.width(4.dp))
                                                                                Text(if (inPlaylistSearchQuery.isNotBlank()) "播放筛选 (${displayedSongs.size})" else "全部播放 (${currentPlaylist.songs.size})")
                                                                            }

                                                                            if (!currentPlaylist.isSystemLocalPlaylist && hasApi) {
                                                                                Spacer(modifier = Modifier.width(8.dp))
                                                                                FilledTonalButton(
                                                                                    onClick = { triggerManualPlaylistDownload(currentPlaylist) },
                                                                                    shapes = ButtonDefaults.shapes(),
                                                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                                                    modifier = Modifier.testTag("btn_playlist_manual_download")
                                                                                ) {
                                                                                    Icon(
                                                                                        imageVector = Icons.Rounded.Download,
                                                                                        contentDescription = "下载未下载歌曲",
                                                                                        modifier = Modifier.size(16.dp)
                                                                                    )
                                                                                    Spacer(modifier = Modifier.width(4.dp))
                                                                                    Text("下载", fontSize = 12.sp)
                                                                                }
                                                                            }

                                                                            if (isCurrentMediaInThisLocalPlaylist) {
                                                                                Spacer(modifier = Modifier.width(8.dp))
                                                                                FilledTonalButton(
                                                                                    onClick = {
                                                                                        scope.launch {
                                                                                            val cur = currentMedia
                                                                                            val isTarget = { songDto: Akari.NCM.player.data.PlayableMediaDTO ->
                                                                                                val m = songDto.toPlayableMedia()
                                                                                                m.id == cur?.id || (cur is PlayableMedia.LocalNcm && songDto.uri != null && songDto.uri == cur.uri)
                                                                                            }
                                                                                            if (inPlaylistSearchQuery.isNotBlank() && displayedSongs.none { (_, songDto, _) -> isTarget(songDto) }) {
                                                                                                inPlaylistSearchQuery = ""
                                                                                            }
                                                                                            if (matchFilterMode != 0 && displayedSongs.none { (_, songDto, _) -> isTarget(songDto) }) {
                                                                                                matchFilterMode = 0
                                                                                            }
                                                                                            val targetIdx = displayedSongs.indexOfFirst { (_, songDto, _) -> isTarget(songDto) }
                                                                                            if (targetIdx >= 0) {
                                                                                                localPlaylistListState.animateScrollToItem(localHeaderItemCount + targetIdx)
                                                                                            }
                                                                                        }
                                                                                    },
                                                                                    shapes = ButtonDefaults.shapes(),
                                                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                                                    modifier = Modifier.testTag("btn_locate_local_track")
                                                                                ) {
                                                                                    Icon(
                                                                                        imageVector = Icons.Rounded.MyLocation,
                                                                                        contentDescription = "定位当前播放",
                                                                                        modifier = Modifier.size(16.dp)
                                                                                    )
                                                                                    Spacer(modifier = Modifier.width(4.dp))
                                                                                    Text("定位", fontSize = 12.sp)
                                                                                }
                                                                            }

                                                                            if (showMatchStatusPreference) {
                                                                                Spacer(modifier = Modifier.width(12.dp))
                                                                                Row(
                                                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                                                    verticalAlignment = Alignment.CenterVertically
                                                                                ) {
                                                                                    FilterChip(
                                                                                        selected = matchFilterMode == 0,
                                                                                        onClick = { matchFilterMode = 0 },
                                                                                        label = { Text("全部 (${songMatchTriples.size})", fontSize = 12.sp) }
                                                                                    )
                                                                                    FilterChip(
                                                                                        selected = matchFilterMode == 1,
                                                                                        onClick = { matchFilterMode = 1 },
                                                                                        label = { Text("已匹配 ($matchedCount)", fontSize = 12.sp) }
                                                                                    )
                                                                                    FilterChip(
                                                                                        selected = matchFilterMode == 2,
                                                                                        onClick = { matchFilterMode = 2 },
                                                                                        label = { Text("未匹配 ($unmatchedCount)", fontSize = 12.sp) }
                                                                                    )
                                                                                }
                                                                            }
                                                                        }
                                                                    } else {
                                                                        Spacer(modifier = Modifier.height(0.dp))
                                                                    }
                                                                    }
                                                                }

                                                                if (showPinnedDownloadBanner) {
                                                                    item(key = "downloaded_queue_pinned_banner") {
                                                                        DownloadQueuePinnedBanner(
                                                                            queueProgress = downloadQueueProgress,
                                                                            onClick = { showDownloadQueueSheet = true }
                                                                        )
                                                                    }
                                                                }

                                                                if (currentPlaylist.songs.isEmpty() || displayedSongs.isEmpty()) {
                                                                    item(key = "local_empty_state") {
                                                                        Box(
                                                                            modifier = Modifier
                                                                                .fillParentMaxHeight(0.65f)
                                                                                .fillMaxWidth(),
                                                                            contentAlignment = Alignment.Center
                                                                        ) {
                                                                            Text(
                                                                                text = if (currentPlaylist.songs.isEmpty()) {
                                                                                    "歌单内暂无歌曲"
                                                                                } else if (inPlaylistSearchQuery.isNotBlank()) {
                                                                                    "未在歌单内找到匹配歌曲"
                                                                                } else if (matchFilterMode == 1) {
                                                                                    "暂无已匹配的歌曲"
                                                                                } else {
                                                                                    "暂无未匹配的歌曲"
                                                                                },
                                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                            )
                                                                        }
                                                                    }
                                                                } else {
                                                                    items(displayedSongs, key = { it.first.stableKey }) { (entry, songDto, isMatched) ->
                                                                        val media = songDto.toPlayableMedia()
                                                                        val trackKey = entry.stableKey
                                                                        val isTrackSelected = trackKey in selectedTrackKeys
                                                                        val isDraggingThis = draggedTrackKey == trackKey && isTrackDragVisualActive
                                                                        val dragScale by animateFloatAsState(
                                                                            targetValue = if (isDraggingThis) 1.02f else 1f,
                                                                            label = "TrackDragScale"
                                                                        )
                                                                        val trackItemModifier = if (canDragReorderTracks) {
                                                                            Modifier
                                                                                .zIndex(if (isDraggingThis) 10f else 0f)
                                                                                .graphicsLayer {
                                                                                    translationY = if (isDraggingThis) {
                                                                                        val draggedInfo = localPlaylistListState.layoutInfo.visibleItemsInfo
                                                                                            .firstOrNull { it.key == trackKey }
                                                                                        if (draggedInfo != null) {
                                                                                            computeDraggedItemTranslationY(
                                                                                                pointerYInList = draggedTrackPointerY,
                                                                                                grabOffsetInItem = draggedTrackGrabOffsetY,
                                                                                                currentItemOffset = draggedInfo.offset
                                                                                            )
                                                                                        } else 0f
                                                                                    } else 0f
                                                                                    scaleX = dragScale
                                                                                    scaleY = dragScale
                                                                                }
                                                                                .testTag("playlist_track_item_${media.id}")
                                                                        } else {
                                                                            Modifier.testTag("playlist_track_item_${media.id}")
                                                                        }

                                                                        SongItem(
                                                                            media = media,
                                                                            isCurrentTrack = currentMedia?.id == media.id,
                                                                            isPlaying = isPlaying && currentMedia?.id == media.id,
                                                                            isLocalMatch = isMatched,
                                                                            isMultiSelectMode = isTrackMultiSelectMode,
                                                                            isSelected = isTrackSelected,
                                                                            onLongClick = if (canDragReorderTracks) {
                                                                                null
                                                                            } else {
                                                                                {
                                                                                    isTrackMultiSelectMode = true
                                                                                    selectedTrackKeys = selectedTrackKeys + trackKey
                                                                                }
                                                                            },
                                                                            onClick = {
                                                                                if (suppressNextTrackClick) {
                                                                                    suppressNextTrackClick = false
                                                                                    return@SongItem
                                                                                }
                                                                                if (isTrackMultiSelectMode) {
                                                                                    selectedTrackKeys = if (isTrackSelected) {
                                                                                        selectedTrackKeys - trackKey
                                                                                    } else {
                                                                                        selectedTrackKeys + trackKey
                                                                                    }
                                                                                } else {
                                                                                    val songsSource = if (inPlaylistSearchQuery.isNotBlank() || matchFilterMode == 0) {
                                                                                        currentPlaylist.songs
                                                                                    } else {
                                                                                        displayedSongs.map { it.second }
                                                                                    }
                                                                                    val playableList = songsSource.map { dto ->
                                                                                        val m = dto.toPlayableMedia()
                                                                                        if (m is PlayableMedia.Online) {
                                                                                            playlistManager.findLocalMatch(m) ?: m
                                                                                        } else m
                                                                                    }
                                                                                    val targetIndex = playableList.indexOfFirst { it.id == media.id }.coerceAtLeast(0)
                                                                                    playerEngine.loadPlaylist(playableList, targetIndex, detailPlaylistSourceType)
                                                                                    playerEngine.play()
                                                                                }
                                                                            },
                                                                            onActionClick = {
                                                                                actionMedia = media
                                                                                actionPlaylistContext = currentPlaylist
                                                                                actionRemoveCallback = {
                                                                                    playlistManager.removeSongFromPlaylist(currentPlaylist.id, media.id)
                                                                                    selectedPlaylistForDetail = playlistManager.playlists.value.find { it.id == currentPlaylist.id }
                                                                                    if (currentPlaylist.ncmPlaylistId != null) {
                                                                                        scope.launch(Dispatchers.IO) {
                                                                                            ncmApi.updatePlaylistTracks("del", currentPlaylist.ncmPlaylistId, media.id)
                                                                                        }
                                                                                    }
                                                                                }
                                                                            },
                                                                            canDragReorder = canDragReorderTracks,
                                                                            isDragging = isDraggingThis,
                                                                            modifier = trackItemModifier
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }

                                                    if (showBatchAddTracksDialog) {
                                                        val selectedMedias = remember(workingTracks, selectedTrackKeys) {
                                                            workingTracks.mapNotNull { entry ->
                                                                if (entry.stableKey in selectedTrackKeys) entry.song.toPlayableMedia() else null
                                                            }
                                                        }
                                                        if (selectedMedias.isNotEmpty()) {
                                                            AddSongsToPlaylistDialog(
                                                                songs = selectedMedias,
                                                                playlistManager = playlistManager,
                                                                ncmApi = ncmApi,
                                                                excludedPlaylistId = currentPlaylist.id,
                                                                excludedNcmPlaylistId = currentPlaylist.ncmPlaylistId,
                                                                onDismiss = { showBatchAddTracksDialog = false },
                                                                onAdded = { playlistName, addedCount ->
                                                                    val msg = if (addedCount > 0) {
                                                                        "已添加 $addedCount 首歌曲至《$playlistName》"
                                                                    } else {
                                                                        "所选歌曲已在《$playlistName》中"
                                                                    }
                                                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                                    isTrackMultiSelectMode = false
                                                                    selectedTrackKeys = emptySet()
                                                                }
                                                            )
                                                        } else {
                                                            showBatchAddTracksDialog = false
                                                        }
                                                    }
                                                } else {
                                                    // 我的页面（个人信息 + 歌单管理与排序）
                                                    Column(modifier = Modifier.fillMaxSize()) {
                                                        MainTopAppBar(
                                                            onSearch = { showSearchScreen = true },
                                                            onSettings = { showSettingsScreen = true }
                                                        )
                                                        Box(
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .fillMaxWidth()
                                                        ) {
                                                            PlaylistsView(
                                                                playlists = customPlaylists,
                                                                playlistManager = playlistManager,
                                                                sessionManager = sessionManager,
                                                                isLoggedIn = isLoggedIn,
                                                                hasApi = hasApi,
                                                                downloadQueueProgress = downloadQueueProgress,
                                                                onSelectPlaylist = { selectedPlaylistForDetail = it },
                                                                onReSyncPlaylist = reSyncPlaylist,
                                                                onCreatePlaylist = { createAsCloudPlaylist = hasApi && isLoggedIn; createAsPrivateCloudPlaylist = false; showCreateDialog = true },
                                                                onSyncCloudPlaylists = triggerFullCloudSync,
                                                                onSyncPlaylistOrder = { orderedCloudIds ->
                                                                    if (hasApi && isLoggedIn && orderedCloudIds.size >= 2) {
                                                                        scope.launch {
                                                                            val syncResult = withContext(Dispatchers.IO) {
                                                                                ncmApi.updatePlaylistOrder(orderedCloudIds)
                                                                            }
                                                                            if (syncResult.isSuccess) {
                                                                                Toast.makeText(context, "歌单顺序已同步至云端", Toast.LENGTH_SHORT).show()
                                                                            } else {
                                                                                val errMsg = syncResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() } ?: "同步歌单顺序失败"
                                                                                Toast.makeText(context, "本地已排序，云端同步失败：$errMsg", Toast.LENGTH_SHORT).show()
                                                                            }
                                                                        }
                                                                    }
                                                                },
                                                                onOpenProfileEdit = { showProfileEditDialog = true },
                                                                onOpenLogin = { showWebLoginScreen = true },
                                                                onOpenCloudDrive = { showCloudDriveScreen = true },
                                                                applyNavBarBottomInset = useNavRail
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // 常驻悬浮底部播放状态栏（无外圈背景遮罩，直接悬浮于主页面内容上方）
                            if (!isGlasmioActive) {
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = !showPlayerScreen && !showSearchScreen,
                                    enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(300, easing = FastOutSlowInEasing)) + fadeIn(tween(240)),
                                    exit = slideOutVertically(targetOffsetY = { it }, animationSpec = tween(240, easing = FastOutSlowInEasing)) + fadeOut(tween(200)),
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .then(
                                            if (useNavRail) Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                                            else Modifier
                                        )
                                ) {
                                    MiniPlayerBar(
                                        media = currentMedia,
                                        isPlaying = isPlaying,
                                        positionMsFlow = playerEngine.currentPositionMs,
                                        durationMs = durationMs,
                                        onTogglePlayPause = { playerEngine.togglePlayPause() },
                                        onClick = {
                                            if (currentMedia != null) {
                                                showPlayerScreen = true
                                            }
                                        },
                                        onSkipNext = { playerEngine.skipToNext() },
                                        onSkipPrevious = { playerEngine.skipToPrevious() },
                                        onQueueClick = { showQueueBottomSheet = true }
                                    )
                                }
                            }
                        }
                    }
                }
                    },
                    overlayContent = {
                        if (isGlasmioActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            if (useNavRail) {
                                AmeGlasmioNavRail(
                                    hasApi = hasApi,
                                    selectedTab = selectedTab,
                                    onSelectHome = {
                                        if (selectedTab == 0 && selectedOnlinePlaylist != null) {
                                            selectedOnlinePlaylist = null
                                        }
                                        selectedTab = 0
                                        selectedPlaylistForDetail = null
                                    },
                                    onSelectPlaylists = {
                                        selectedTab = 1
                                    },
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .windowInsetsPadding(WindowInsets.statusBars)
                                )
                            }

                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .then(if (useNavRail) Modifier.padding(start = 82.dp) else Modifier)
                                    .windowInsetsPadding(WindowInsets.navigationBars)
                                    .padding(bottom = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = !showPlayerScreen && !showSearchScreen,
                                    enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(300, easing = FastOutSlowInEasing)) + fadeIn(tween(240)),
                                    exit = slideOutVertically(targetOffsetY = { it }, animationSpec = tween(240, easing = FastOutSlowInEasing)) + fadeOut(tween(200))
                                ) {
                                    MiniPlayerBar(
                                        media = currentMedia,
                                        isPlaying = isPlaying,
                                        positionMsFlow = playerEngine.currentPositionMs,
                                        durationMs = durationMs,
                                        onTogglePlayPause = { playerEngine.togglePlayPause() },
                                        onClick = {
                                            if (currentMedia != null) {
                                                showPlayerScreen = true
                                            }
                                        },
                                        onSkipNext = { playerEngine.skipToNext() },
                                        onSkipPrevious = { playerEngine.skipToPrevious() },
                                        onQueueClick = { showQueueBottomSheet = true }
                                    )
                                }

                                if (!useNavRail) {
                                    AmeGlasmioBottomNavigationBar(
                                        hasApi = hasApi,
                                        selectedTab = selectedTab,
                                        onSelectHome = {
                                            if (selectedTab == 0 && selectedOnlinePlaylist != null) {
                                                selectedOnlinePlaylist = null
                                            }
                                            selectedTab = 0
                                            selectedPlaylistForDetail = null
                                        },
                                        onReselectHome = {
                                            if (selectedOnlinePlaylist != null) {
                                                selectedOnlinePlaylist = null
                                            }
                                        },
                                        onSelectPlaylists = {
                                            selectedTab = 1
                                        }
                                    )
                                }
                            }
                        }
                    }
                )

                if (topLevelScreen != TopLevelScreen.MAIN && isTopBackActive) {
                    val topScrimAlpha = 0.42f * (1f - PredictiveBackEasing.transform(activeTopBackProgress.coerceIn(0f, 1f)))
                    if (topScrimAlpha > 0.005f) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = topScrimAlpha))
                        )
                    }
                }
            }

        AnimatedVisibility(
            visible = showSearchScreen,
            enter = slideInHorizontally(initialOffsetX = { it }, animationSpec = tween(400)) + fadeIn(tween(300)),
            exit = if (searchBackState.isDismissedByGesture) {
                ExitTransition.None
            } else {
                slideOutHorizontally(targetOffsetX = { it }, animationSpec = tween(320)) + fadeOut(tween(250))
            },
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (showPlayerScreen && playerBackState.isVisibleInBackground) {
                            Modifier.predictiveBackBackground(
                                progress = playerBackState.progress,
                                swipeEdge = playerBackState.swipeEdge
                            )
                        } else {
                            Modifier.predictiveBackForeground(state = searchBackState, pullDownDp = 12f)
                        }
                    )
            ) {
                SearchScreen(
                    playerState = playerEngine,
                    playerController = playerEngine,
                    ncmApi = ncmApi,
                    playlistManager = playlistManager,
                    searchHistoryManager = searchHistoryManager,
                    openRecognitionRequests = openRecognitionRequests,
                    onBack = { showSearchScreen = false },
                    onSongActionClick = { media, playlistCtx ->
                        actionMedia = media
                        actionPlaylistContext = playlistCtx
                        actionRemoveCallback = null
                    },
                    onOpenPlaylistTarget = { target ->
                        selectedOnlinePlaylist = target
                        selectedTab = 0
                        showSearchScreen = false
                    },
                    onInputProgressChanged = { inProgress ->
                        isSearchInputInProgress = inProgress
                    }
                )
            }
        }

        AnimatedVisibility(
            visible = showCloudDriveScreen,
            enter = slideInHorizontally(initialOffsetX = { it }, animationSpec = tween(400)) + fadeIn(tween(300)),
            exit = if (cloudDriveBackState.isDismissedByGesture) {
                ExitTransition.None
            } else {
                slideOutHorizontally(targetOffsetX = { it }, animationSpec = tween(320)) + fadeOut(tween(250))
            },
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .predictiveBackForeground(state = cloudDriveBackState, pullDownDp = 12f)
            ) {
                CloudDriveScreen(
                    ncmApi = ncmApi,
                    uploadManager = cloudUploadManager,
                    audioDownloadManager = audioDownloadManager,
                    currentPlayingId = currentMedia?.id,
                    onBack = { showCloudDriveScreen = false },
                    onPlayTracks = { tracks, startIndex, sourceType ->
                        playerEngine.loadPlaylist(tracks, startIndex, sourceType)
                        playerEngine.play()
                    },
                    onInsertPlayNext = { media ->
                        playerEngine.insertAsNext(media)
                    },
                    onOpenWiki = { media ->
                        wikiTargetMedia = media
                    },
                    onOpenComments = { media ->
                        commentTargetMedia = media
                    }
                )
            }
        }

        // 搜索页与音乐云盘悬浮迷你播放条（位于 SearchScreen / CloudDriveScreen 上方，低于 PlayerScreen / SettingsScreen / PlayQueueDrawer）
        AnimatedVisibility(
            visible = (showSearchScreen || showCloudDriveScreen) && !showPlayerScreen && !showSettingsScreen && !showLogScreen && !showWebLoginScreen && !(showSearchScreen && isSearchInputInProgress),
            enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(300, easing = FastOutSlowInEasing)) + fadeIn(tween(240)),
            exit = slideOutVertically(targetOffsetY = { it }, animationSpec = tween(240, easing = FastOutSlowInEasing)) + fadeOut(tween(200)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
        ) {
            MiniPlayerBar(
                media = currentMedia,
                isPlaying = isPlaying,
                positionMsFlow = playerEngine.currentPositionMs,
                durationMs = durationMs,
                onTogglePlayPause = { playerEngine.togglePlayPause() },
                onClick = {
                    if (currentMedia != null) {
                        showPlayerScreen = true
                    }
                },
                onSkipNext = { playerEngine.skipToNext() },
                onSkipPrevious = { playerEngine.skipToPrevious() },
                onQueueClick = { showQueueBottomSheet = true }
            )
        }

        AnimatedVisibility(
            visible = showPlayerScreen,
            enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(400)) + fadeIn(tween(300)),
            exit = if (playerBackState.isDismissedByGesture) {
                ExitTransition.None
            } else {
                slideOutVertically(targetOffsetY = { it }, animationSpec = tween(320)) + fadeOut(tween(250))
            },
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .predictiveBackForeground(state = playerBackState, pullDownDp = 42f)
            ) {
                val eqState by playerEngine.eqState.collectAsState()
                val eqCallbacks = remember(playerEngine) {
                    Akari.NCM.player.ui.component.ParametricEqCallbacks(
                        onSetEnabled = { playerEngine.setEqEnabled(it) },
                        onSetMode = { playerEngine.setEqMode(it) },
                        onSetManualEqStyle = { playerEngine.setManualEqStyle(it) },
                        onUpdateManualBands = { playerEngine.updateManualEqBands(it) },
                        onUpdateGraphicEqGains = { playerEngine.updateGraphicEqGains(it) },
                        onConvertGraphicToParametric = { playerEngine.convertGraphicEqToParametric() },
                        onSetAutoPreamp = { playerEngine.setEqAutoPreamp(it) },
                        onSetPreampOffsetDb = { playerEngine.setEqPreampOffsetDb(it) },
                        onSetManualPreampDb = { playerEngine.setEqManualPreampDb(it) },
                        onSelectHeadphoneA = { playerEngine.selectOpraHeadphoneA(it) },
                        onSelectHeadphoneB = { playerEngine.selectOpraHeadphoneB(it) },
                        onSaveUserPreset = { playerEngine.saveUserEqPreset(it) },
                        onApplyUserPreset = { playerEngine.applyUserEqPreset(it) },
                        onDeleteUserPreset = { playerEngine.deleteUserEqPreset(it) },
                        onSetRememberPerOutputDevice = { playerEngine.setEqRememberPerOutputDevice(it) },
                        onSetPreferUsbHardwareVolume = { playerEngine.setUsbPreferHardwareVolume(it) },
                        onSetCatalogSource = { playerEngine.setEqCatalogSource(it) },
                        onSetSquigTargetCurve = { playerEngine.setSquigTargetCurve(it) },
                        onRefreshOpraCatalog = { playerEngine.refreshOpraCatalog(forceRefresh = true) },
                        onEnsureOpraCatalog = { playerEngine.refreshOpraCatalog(forceRefresh = false) }
                    )
                }
                PlayerScreen(
                    playerState = playerEngine,
                    playerController = playerEngine,
                    ncmApi = ncmApi,
                    playlistManager = playlistManager,
                    sessionManager = sessionManager,
                    audioDownloadManager = audioDownloadManager,
                    onRequestDownload = { songToDownload ->
                        pendingDownloadSong = songToDownload
                    },
                    onBackClick = { showPlayerScreen = false },
                    onAddToPlaylistClick = { songToAddToPlaylist = currentMedia },
                    onToggleQueueClick = {
                        showPlayerScreen = false
                        selectedTab = 0
                    },
                    onNavigateToArtist = { artist ->
                        showPlayerScreen = false
                        selectedTab = 0
                        selectedOnlinePlaylist = OnlinePlaylistTarget(
                            id = artist.id,
                            title = artist.name,
                            creatorName = artist.name,
                            description = "歌手精选 · ${artist.name}",
                            isArtist = true
                        )
                    },
                    onNavigateToAlbum = { albumId, albumName, artistName, coverUrl ->
                        showPlayerScreen = false
                        selectedTab = 0
                        selectedOnlinePlaylist = OnlinePlaylistTarget(
                            id = albumId,
                            title = albumName,
                            coverImgUrl = coverUrl ?: "",
                            creatorName = artistName,
                            description = "专辑 · $artistName",
                            isAlbum = true
                        )
                    },
                    sharedCoverPalette = Triple(queueActiveTrack, queuePalette, queueBlurCoverBg),
                    isSystemBarOverrideActive = showPlayerScreen,
                    dynamicBgController = dynamicBgController,
                    floatingLyricController = floatingLyricController,
                    eqStateOverride = eqState,
                    eqCallbacksOverride = eqCallbacks,
                    onOpenRelatedPlaylist = { target ->
                        showPlayerScreen = false
                        showCloudDriveScreen = false
                        selectedTab = 0
                        selectedOnlinePlaylist = target
                    }
                )
            }
        }

        AnimatedVisibility(
            visible = showSettingsScreen,
            enter = slideInHorizontally(initialOffsetX = { it }, animationSpec = tween(400)) + fadeIn(tween(300)),
            exit = if (settingsBackState.isDismissedByGesture) {
                ExitTransition.None
            } else {
                slideOutHorizontally(targetOffsetX = { it }, animationSpec = tween(320)) + fadeOut(tween(250))
            },
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (showLogScreen && logBackState.isVisibleInBackground) {
                            Modifier.predictiveBackBackground(
                                progress = logBackState.progress,
                                swipeEdge = logBackState.swipeEdge
                            )
                        } else if (showWebLoginScreen && webLoginBackState.isVisibleInBackground) {
                            Modifier.predictiveBackBackground(
                                progress = webLoginBackState.progress,
                                swipeEdge = webLoginBackState.swipeEdge
                            )
                        } else {
                            Modifier.predictiveBackForeground(state = settingsBackState, pullDownDp = 12f)
                        }
                    )
            ) {
                val eqState by playerEngine.eqState.collectAsState()
                val eqCallbacks = remember(playerEngine) {
                    Akari.NCM.player.ui.component.ParametricEqCallbacks(
                        onSetEnabled = { playerEngine.setEqEnabled(it) },
                        onSetMode = { playerEngine.setEqMode(it) },
                        onSetManualEqStyle = { playerEngine.setManualEqStyle(it) },
                        onUpdateManualBands = { playerEngine.updateManualEqBands(it) },
                        onUpdateGraphicEqGains = { playerEngine.updateGraphicEqGains(it) },
                        onConvertGraphicToParametric = { playerEngine.convertGraphicEqToParametric() },
                        onSetAutoPreamp = { playerEngine.setEqAutoPreamp(it) },
                        onSetPreampOffsetDb = { playerEngine.setEqPreampOffsetDb(it) },
                        onSetManualPreampDb = { playerEngine.setEqManualPreampDb(it) },
                        onSelectHeadphoneA = { playerEngine.selectOpraHeadphoneA(it) },
                        onSelectHeadphoneB = { playerEngine.selectOpraHeadphoneB(it) },
                        onSaveUserPreset = { playerEngine.saveUserEqPreset(it) },
                        onApplyUserPreset = { playerEngine.applyUserEqPreset(it) },
                        onDeleteUserPreset = { playerEngine.deleteUserEqPreset(it) },
                        onSetRememberPerOutputDevice = { playerEngine.setEqRememberPerOutputDevice(it) },
                        onSetPreferUsbHardwareVolume = { playerEngine.setUsbPreferHardwareVolume(it) },
                        onSetCatalogSource = { playerEngine.setEqCatalogSource(it) },
                        onSetSquigTargetCurve = { playerEngine.setSquigTargetCurve(it) },
                        onRefreshOpraCatalog = { playerEngine.refreshOpraCatalog(forceRefresh = true) },
                        onEnsureOpraCatalog = { playerEngine.refreshOpraCatalog(forceRefresh = false) }
                    )
                }
                SettingsScreen(
                    sessionManager = sessionManager,
                    ncmApi = ncmApi,
                    localFolderManager = localFolderManager,
                    audioDownloadManager = audioDownloadManager,
                    onOpenLog = { showLogScreen = true },
                    onOpenWebLogin = { showWebLoginScreen = true },
                    floatingLyricController = floatingLyricController,
                    videoCacheManager = videoCacheManager,
                    backHandlerEnabled = !showLogScreen && !showWebLoginScreen,
                    eqState = eqState,
                    eqCallbacks = eqCallbacks,
                    onBack = { showSettingsScreen = false }
                )
            }
        }

        AnimatedVisibility(
            visible = showWebLoginScreen,
            enter = slideInHorizontally(initialOffsetX = { it }, animationSpec = tween(400)) + fadeIn(tween(300)),
            exit = if (webLoginBackState.isDismissedByGesture) {
                ExitTransition.None
            } else {
                slideOutHorizontally(targetOffsetX = { it }, animationSpec = tween(320)) + fadeOut(tween(250))
            },
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .predictiveBackForeground(state = webLoginBackState, pullDownDp = 12f)
            ) {
                WebViewLoginScreen(
                    sessionManager = sessionManager,
                    ncmApi = ncmApi,
                    onLoginSuccess = {
                        showWebLoginScreen = false
                        homepageRefreshTrigger++
                        scope.launch(Dispatchers.IO) {
                            playlistManager.syncAllCloudPlaylistsSilently(ncmApi, sessionManager)
                            val downloadReport = audioDownloadManager.triggerAutoDownloadForEligiblePlaylistsDetailed(
                                blockedSongIds = latestScanBlockedSongIds,
                                hasLocalScanIssues = latestScanHasIssues
                            )
                            if (downloadReport.unmatchedLocalIssues.isNotEmpty()) {
                                withContext(Dispatchers.Main) {
                                    localMatchFailureIssues = LocalFolderManager.mergeFolderIssues(
                                        localMatchFailureIssues,
                                        downloadReport.unmatchedLocalIssues
                                    )
                                }
                            }
                        }
                        Toast.makeText(context, "网易云账号登录成功！", Toast.LENGTH_SHORT).show()
                    },
                    onBack = { showWebLoginScreen = false }
                )
            }
        }

        AnimatedVisibility(
            visible = showLogScreen,
            enter = slideInHorizontally(initialOffsetX = { it }, animationSpec = tween(400)) + fadeIn(tween(300)),
            exit = if (logBackState.isDismissedByGesture) {
                ExitTransition.None
            } else {
                slideOutHorizontally(targetOffsetX = { it }, animationSpec = tween(320)) + fadeOut(tween(250))
            },
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .predictiveBackForeground(state = logBackState, pullDownDp = 12f)
            ) {
                LogScreen(
                    onBack = { showLogScreen = false }
                )
            }
        }
        // Main Page Unified Play Queue Drawer (Portrait pull-down drawer + Landscape themed sheet)
        PortraitPullDownDrawerOverlay(
            visible = !isLandscape && showQueueBottomSheet,
            drawerState = mainQueueDrawerState,
            sheetTestTag = "play_queue_sheet",
            systemBarPalette = queuePalette,
            systemBarOverrideKey = "main_play_queue_drawer"
        ) {
            SaltPlayQueueView(
                playerState = playerEngine,
                playerController = playerEngine,
                displayedTrack = queueActiveTrack,
                palette = queuePalette,
                blurCoverBg = queueBlurCoverBg,
                pullHintText = "下滑此处返回",
                pullHandleTestTag = "play_queue_pull_handle",
                currentPullOffsetPx = { mainQueueDrawerState.pullOffsetPx.value },
                onPullDelta = mainQueueDrawerState.onPullDelta,
                onPullSettle = mainQueueDrawerState.onPullSettle,
                onDismiss = { showQueueBottomSheet = false }
            )
        }
    }

    // Landscape Play Queue BottomSheet (Unified Salt Theme Style)
    if (isLandscape && showQueueBottomSheet) {
        SaltLandscapePlayQueueSheet(
            playerState = playerEngine,
            playerController = playerEngine,
            palette = queuePalette,
            onDismiss = { showQueueBottomSheet = false }
        )
    }

    // Add To Playlist Dialog
    if (songToAddToPlaylist != null) {
        val targetSongForPlaylist = songToAddToPlaylist!!
        AddToPlaylistDialog(
            song = targetSongForPlaylist,
            playlistManager = playlistManager,
            ncmApi = ncmApi,
            onDismiss = { songToAddToPlaylist = null },
            onAdded = { playlistName ->
                val targetPlaylist = playlistManager.playlists.value.find { it.name == playlistName }
                val toastMsg = if (targetPlaylist != null && audioDownloadManager.isAutoDownloadEnabledForPlaylist(targetPlaylist)) {
                    val batch = audioDownloadManager.autoDownloadPlaylist(
                        targetPlaylist,
                        forceManual = false,
                        blockedSongIds = latestScanBlockedSongIds,
                        hasLocalScanIssues = latestScanHasIssues
                    )
                    if (batch.unmatchedLocalIssues.isNotEmpty()) {
                        localMatchFailureIssues = LocalFolderManager.mergeFolderIssues(
                            localMatchFailureIssues,
                            batch.unmatchedLocalIssues
                        )
                    }
                    when {
                        batch.enqueuedCount > 0 -> "已添加至歌单: $playlistName，正在自动下载"
                        batch.skippedNotWifi -> "已添加至歌单: $playlistName（当前非 Wi-Fi，已跳过自动下载）"
                        else -> "已添加至歌单: $playlistName"
                    }
                } else {
                    "已添加至歌单: $playlistName"
                }
                Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
            }
        )
    }

    // 歌曲操作弹窗 (Song Action BottomSheet)
    if (actionMedia != null) {
        val targetActionMedia = actionMedia!!
        val isFav = remember(targetActionMedia.id, favoriteSongIds) {
            playlistManager.isFavorite(targetActionMedia.id)
        }
        val isLocalPlaylistAction = actionPlaylistContext != null &&
            (actionPlaylistContext!!.ncmPlaylistId == null ||
                actionPlaylistContext!!.ncmPlaylistId == PlaylistManager.LOCAL_FOLDER_PLAYLIST_ID ||
                actionPlaylistContext!!.ncmPlaylistId == PlaylistManager.DOWNLOADED_PLAYLIST_ID)
        val downloadableMedia = remember(targetActionMedia, isLocalPlaylistAction) {
            when (targetActionMedia) {
                is PlayableMedia.Online -> targetActionMedia
                is PlayableMedia.LocalNcm -> {
                    if (!isLocalPlaylistAction && targetActionMedia.id.toLongOrNull() != null) {
                        PlayableMedia.Online(
                            id = targetActionMedia.id,
                            title = targetActionMedia.title,
                            artist = targetActionMedia.artist,
                            album = targetActionMedia.album,
                            coverUrl = targetActionMedia.coverUrl,
                            durationMs = targetActionMedia.durationMs
                        )
                    } else null
                }
            }
        }
        val activeDownloadTasks by audioDownloadManager.activeTasks.collectAsState()
        val downloadedTracks by audioDownloadManager.downloadedTracks.collectAsState()
        val isAlreadyDownloaded = remember(downloadableMedia?.id, downloadedTracks) {
            downloadableMedia != null && downloadedTracks.any { it.songId == downloadableMedia.id }
        }
        val isCurrentlyDownloading = remember(downloadableMedia?.id, activeDownloadTasks) {
            val status = downloadableMedia?.let { activeDownloadTasks[it.id]?.status }
            status == DownloadStatus.QUEUED || status == DownloadStatus.DOWNLOADING
        }
        val localEmbedCandidate = (targetActionMedia as? PlayableMedia.LocalNcm)?.takeIf { !it.isNcm }
        val latestActionPlaylist = actionPlaylistContext?.let { ctx ->
            customPlaylists.find { it.id == ctx.id } ?: ctx
        }
        val wikiCommentEligibleId = remember(targetActionMedia) {
            Akari.NCM.player.core.wiki.resolveNeteaseSongIdForWikiOrComments(targetActionMedia)
        }
        val uploadLocalCandidate = targetActionMedia as? PlayableMedia.LocalNcm
        SongActionBottomSheet(
            media = targetActionMedia,
            currentPlaylist = latestActionPlaylist,
            isFavorite = isFav,
            showFavoriteAction = hasApi && isLoggedIn && !isLocalPlaylistAction,
            showDownloadAction = hasApi && downloadableMedia != null,
            isDownloaded = isAlreadyDownloaded,
            isDownloading = isCurrentlyDownloading,
            showEmbedMetadataAction = hasApi && localEmbedCandidate != null,
            hasEmbeddedMetadata = localEmbedCandidate?.hasEmbeddedNcmMetadata == true,
            showWikiAction = hasApi && wikiCommentEligibleId != null,
            showCommentsAction = hasApi && wikiCommentEligibleId != null,
            showUploadToCloudAction = hasApi && isLoggedIn && uploadLocalCandidate != null,
            onDismiss = {
                actionMedia = null
                actionPlaylistContext = null
                actionRemoveCallback = null
            },
            onPlayNext = {
                playerEngine.insertAsNext(targetActionMedia)
                Toast.makeText(context, "已设为下一首播放: ${targetActionMedia.title}", Toast.LENGTH_SHORT).show()
            },
            onToggleFavorite = {
                val isNowFav = playlistManager.toggleFavorite(targetActionMedia)
                val autoResult = if (isNowFav) {
                    audioDownloadManager.maybeAutoDownloadOnFavorite(targetActionMedia)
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
                    ncmApi.likeSong(targetActionMedia.id, isNowFav)
                }
            },
            onAddToPlaylist = {
                songToAddToPlaylist = targetActionMedia
            },
            onWikiClick = {
                wikiTargetMedia = targetActionMedia
            },
            onCommentsClick = {
                commentTargetMedia = targetActionMedia
            },
            onUploadToCloudClick = {
                uploadLocalCandidate?.let { localTrack ->
                    val added = cloudUploadManager.enqueueLocalMedia(localTrack)
                    if (added > 0) {
                        val hint = if (localTrack.isNcm) "已加入云盘上传队列（将流式解密 NCM 后上传）" else "已加入云盘上传队列"
                        Toast.makeText(context, hint, Toast.LENGTH_SHORT).show()
                        showMainCloudUploadQueue = true
                    } else {
                        Toast.makeText(context, "该文件已在云盘上传队列中", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onWatchMv = if (targetActionMedia is PlayableMedia.Online && targetActionMedia.mvId > 0L) {
                {
                    context.startActivity(
                        MvPlayerActivity.createIntent(
                            context = context,
                            mvId = targetActionMedia.mvId,
                            title = targetActionMedia.title,
                            artist = targetActionMedia.artist
                        )
                    )
                }
            } else null,
            onDownloadClick = {
                downloadableMedia?.let { pendingDownloadSong = it }
            },
            onEmbedMetadataClick = {
                localEmbedCandidate?.let { mediaToEmbedMetadata = it }
            },
            onRemoveFromCurrentPlaylist = actionRemoveCallback
        )
    }

    wikiTargetMedia?.let { target ->
        val resolvedId = Akari.NCM.player.core.wiki.resolveNeteaseSongIdForWikiOrComments(target)
        if (resolvedId != null) {
            Akari.NCM.player.ui.component.SongWikiSheet(
                songId = resolvedId,
                title = target.title,
                artist = target.artist,
                album = target.album,
                coverUrl = target.coverUrl,
                ncmApi = ncmApi,
                onDismiss = { wikiTargetMedia = null },
                onOpenComments = {
                    wikiTargetMedia = null
                    commentTargetMedia = target
                },
                onPlaySimilarSong = { similar ->
                    wikiTargetMedia = null
                    playerEngine.load(similar)
                    playerEngine.play()
                },
                onOpenRelatedPlaylist = { plTarget ->
                    wikiTargetMedia = null
                    showCloudDriveScreen = false
                    showSearchScreen = false
                    selectedTab = 0
                    selectedOnlinePlaylist = plTarget
                }
            )
        } else {
            wikiTargetMedia = null
        }
    }

    commentTargetMedia?.let { target ->
        val resolvedId = Akari.NCM.player.core.wiki.resolveNeteaseSongIdForWikiOrComments(target)
        if (resolvedId != null) {
            Akari.NCM.player.ui.component.SongCommentSheet(
                songId = resolvedId,
                title = target.title,
                artist = target.artist,
                ncmApi = ncmApi,
                onDismiss = { commentTargetMedia = null },
                onSeekToMs = if (currentMedia?.id == target.id) {
                    { posMs -> playerEngine.seekTo(posMs) }
                } else null,
                onOpenWiki = {
                    commentTargetMedia = null
                    wikiTargetMedia = target
                }
            )
        } else {
            commentTargetMedia = null
        }
    }

    if (showMainCloudUploadQueue) {
        Akari.NCM.player.ui.component.CloudUploadQueueSheet(
            uploadManager = cloudUploadManager,
            onDismiss = { showMainCloudUploadQueue = false }
        )
    }

    // 音频下载目标音质询问弹窗
    pendingDownloadSong?.let { songToDownload ->
        val userProfile by sessionManager.userProfileState.collectAsState()
        val defaultDownloadQuality by sessionManager.downloadQualityState.collectAsState()
        val specialFallbackTarget by sessionManager.specialQualityFallbackState.collectAsState()
        val downloadedTracks by audioDownloadManager.downloadedTracks.collectAsState()
        val userVipTier = if (sessionManager.isLoggedIn()) {
            userProfile?.vipTier ?: VipTier.NONE
        } else {
            VipTier.NONE
        }
        val effectiveDefaultDownloadQuality = remember(defaultDownloadQuality, userProfile, isLoggedIn) {
            sessionManager.getEffectiveDownloadQualityLevel()
        }
        val downloadedQualities = remember(downloadedTracks, songToDownload.id) {
            audioDownloadManager.getDownloadedQualityLevels(songToDownload.id)
        }
        DownloadQualitySelectionDialog(
            song = songToDownload,
            defaultQuality = effectiveDefaultDownloadQuality,
            userVipTier = userVipTier,
            isAlreadyDownloaded = audioDownloadManager.isDownloaded(songToDownload.id),
            downloadedQualities = downloadedQualities,
            specialFallbackTarget = specialFallbackTarget,
            loadAvailableQualities = { ncmApi.getAvailableSongQualities(songToDownload.id) },
            onConfirmDownload = { chosenQuality ->
                pendingDownloadSong = null
                Toast.makeText(
                    context,
                    "开始下载: ${songToDownload.title} (${chosenQuality.label})",
                    Toast.LENGTH_SHORT
                ).show()
                audioDownloadManager.enqueueDownload(songToDownload, chosenQuality) { result ->
                    val toastText = result.fold(
                        onSuccess = { "下载完成: ${songToDownload.title}" },
                        onFailure = { "下载失败: ${it.message ?: "未知错误"}" }
                    )
                    Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { pendingDownloadSong = null }
        )
    }

    // 手动搜索并嵌入网易云元数据弹窗（支持为未嵌入或需重新匹配的本地歌曲写入 UID 与完整标签）
    mediaToEmbedMetadata?.let { localTarget ->
        EmbedMetadataDialog(
            localMedia = localTarget,
            ncmApi = ncmApi,
            onDismiss = { mediaToEmbedMetadata = null },
            onEmbedSuccess = { updatedLocal ->
                mediaToEmbedMetadata = null
                playlistManager.updateLocalTrackMetadata(updatedLocal.uri, updatedLocal)
                audioDownloadManager.updateDownloadedTrackMetadata(updatedLocal.uri, updatedLocal)
                playerEngine.refreshLocalTrackMetadata(updatedLocal)
                selectedPlaylistForDetail = selectedPlaylistForDetail?.let { cur ->
                    playlistManager.playlists.value.find { it.id == cur.id } ?: cur
                }
                Toast.makeText(
                    context,
                    "已嵌入网易云元数据 (UID: ${updatedLocal.id})",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }

    if (localMatchFailureIssues.isNotEmpty()) {
        val totalFailedCount = localMatchFailureIssues.sumOf { it.failedFileNames.size }
        AlertDialog(
            onDismissRequest = { localMatchFailureIssues = emptyList() },
            title = {
                Text(
                    "本地歌曲匹配失败",
                    fontWeight = FontWeight.ExtraBold
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "检测到 $totalFailedCount 个先前下载或本地目录中的文件未能正常匹配，已暂停自动下载以避免重复消耗流量：",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    localMatchFailureIssues.forEach { issue ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "${issue.folderDisplayName}（${issue.failedFileNames.size}）",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            issue.failedFileNames.forEach { fileName ->
                                Text(
                                    text = "• $fileName",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { localMatchFailureIssues = emptyList() }) {
                    Text("我知道了")
                }
            }
        )
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { if (!isCreatingCloudPlaylist) showCreateDialog = false },
            title = { Text("新建歌单", fontWeight = FontWeight.ExtraBold) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = newPlaylistName,
                        onValueChange = { newPlaylistName = it },
                        label = { Text("歌单名称") },
                        singleLine = true,
                        enabled = !isCreatingCloudPlaylist,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (hasApi && isLoggedIn) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = createAsCloudPlaylist,
                                onClick = { if (!isCreatingCloudPlaylist) createAsCloudPlaylist = true },
                                label = { Text("云端歌单") },
                                modifier = Modifier.testTag("main_chip_create_cloud_playlist")
                            )
                            FilterChip(
                                selected = !createAsCloudPlaylist,
                                onClick = { if (!isCreatingCloudPlaylist) createAsCloudPlaylist = false },
                                label = { Text("Ame 本地歌单") },
                                modifier = Modifier.testTag("main_chip_create_local_playlist")
                            )
                        }
                        if (createAsCloudPlaylist) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isCreatingCloudPlaylist) {
                                        createAsPrivateCloudPlaylist = !createAsPrivateCloudPlaylist
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = createAsPrivateCloudPlaylist,
                                    onCheckedChange = { if (!isCreatingCloudPlaylist) createAsPrivateCloudPlaylist = it }
                                )
                                Text("设为隐私歌单", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = if (isCreatingCloudPlaylist) "创建中..." else "创建",
                            style = ExpressiveButtonStyle.FILLED,
                            enabled = !isCreatingCloudPlaylist && newPlaylistName.isNotBlank(),
                            onClick = {
                                val trimmed = newPlaylistName.trim()
                                if (trimmed.isEmpty()) return@AdaptiveButtonSpec
                                if (createAsCloudPlaylist && hasApi && isLoggedIn) {
                                    isCreatingCloudPlaylist = true
                                    scope.launch {
                                        val createdCloud = withContext(Dispatchers.IO) {
                                            ncmApi.createCloudPlaylist(trimmed, privacy = createAsPrivateCloudPlaylist)
                                        }
                                        isCreatingCloudPlaylist = false
                                        if (createdCloud != null) {
                                            playlistManager.createCloudPlaylistRecord(createdCloud)
                                            newPlaylistName = ""
                                            showCreateDialog = false
                                            Toast.makeText(context, "已创建云端歌单「${createdCloud.name}」", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, "创建云端歌单失败，请检查登录状态或网络", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                } else {
                                    playlistManager.createPlaylist(trimmed)
                                    newPlaylistName = ""
                                    showCreateDialog = false
                                }
                            }
                        ),
                        AdaptiveButtonSpec(
                            text = "取消",
                            style = ExpressiveButtonStyle.TEXT,
                            enabled = !isCreatingCloudPlaylist,
                            onClick = { showCreateDialog = false }
                        )
                    )
                )
            }
        )
    }

    val activeDetailPlaylist = selectedPlaylistForDetail?.let { sel ->
        customPlaylists.find { it.id == sel.id } ?: sel
    }

    if (showPlaylistMenuSheet && activeDetailPlaylist != null && !activeDetailPlaylist.isSystemLocalPlaylist) {
        val isFavPlaylist = playlistManager.isFavoriteCloudPlaylist(activeDetailPlaylist)
        val isCloudCreatedEditable = activeDetailPlaylist.isCloudPlaylist &&
            !activeDetailPlaylist.isCloudAlbum &&
            activeDetailPlaylist.resolvedCategory == PlaylistCategory.CREATED
        val isLocalCustomEditable = !activeDetailPlaylist.isCloudPlaylist && !activeDetailPlaylist.isCloudAlbum
        val canEditInfo = (isCloudCreatedEditable && hasApi && isLoggedIn && !isFavPlaylist) || isLocalCustomEditable
        val canTogglePrivacy = isCloudCreatedEditable && hasApi && isLoggedIn && !isFavPlaylist
        val canSortTracks = (isCloudCreatedEditable && hasApi && isLoggedIn) || isLocalCustomEditable
        val isAutoDlEnabled = audioDownloadManager.isAutoDownloadEnabledForPlaylist(activeDetailPlaylist)
        val undownloadedCount = remember(activeDetailPlaylist.songs, downloadedTracksList) {
            val downloadedIds = downloadedTracksList.map { it.songId }.toSet()
            activeDetailPlaylist.songs.count { dto ->
                val media = dto.toPlayableMedia()
                val sid = if (media is PlayableMedia.Online) media.id else media.id.takeIf { it.toLongOrNull() != null }
                sid != null && sid !in downloadedIds
            }
        }
        PlaylistMenuBottomSheet(
            playlist = activeDetailPlaylist,
            isFavoritePlaylist = isFavPlaylist,
            isAutoDownloadEnabled = isAutoDlEnabled,
            isWifiOnlyAutoDownload = autoDownloadWifiOnlyEnabled,
            canEditInfo = canEditInfo,
            canTogglePrivacy = canTogglePrivacy,
            canSortTracks = canSortTracks,
            undownloadedCount = undownloadedCount,
            onDismiss = { showPlaylistMenuSheet = false },
            onToggleAutoDownload = { enabled ->
                if (isFavPlaylist) {
                    sessionManager.setAutoDownloadOnFavoriteEnabled(enabled)
                } else {
                    playlistManager.setPlaylistAutoDownload(activeDetailPlaylist.id, enabled)
                }
                if (enabled) {
                    val refreshed = playlistManager.playlists.value.find { it.id == activeDetailPlaylist.id } ?: activeDetailPlaylist
                    val batch = audioDownloadManager.autoDownloadPlaylist(
                        refreshed,
                        forceManual = false,
                        blockedSongIds = latestScanBlockedSongIds,
                        hasLocalScanIssues = latestScanHasIssues
                    )
                    if (batch.unmatchedLocalIssues.isNotEmpty()) {
                        localMatchFailureIssues = LocalFolderManager.mergeFolderIssues(
                            localMatchFailureIssues,
                            batch.unmatchedLocalIssues
                        )
                    }
                    val msg = when {
                        batch.enqueuedCount > 0 -> "已开启自动下载，正在下载 ${batch.enqueuedCount} 首歌曲"
                        batch.skippedNotWifi -> "已开启自动下载（当前非 Wi-Fi，连入 Wi-Fi 后将自动下载）"
                        else -> "已开启此歌单自动下载"
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "已关闭此歌单自动下载", Toast.LENGTH_SHORT).show()
                }
            },
            onDownloadAllClick = { triggerManualPlaylistDownload(activeDetailPlaylist) },
            onEditInfoClick = { showPlaylistEditDialog = true },
            onSortTracksClick = { showPlaylistSortSheet = true },
            onTogglePrivacy = { nextPrivate ->
                val cloudId = activeDetailPlaylist.ncmPlaylistId
                if (cloudId != null && cloudId > 0L) {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            ncmApi.updatePlaylistPrivacy(cloudId, nextPrivate)
                        }
                        if (result.isSuccess) {
                            val updated = playlistManager.setPlaylistPrivacy(activeDetailPlaylist.id, nextPrivate)
                            if (updated != null && selectedPlaylistForDetail?.id == updated.id) {
                                selectedPlaylistForDetail = updated
                            }
                            Toast.makeText(
                                context,
                                if (nextPrivate) "已设为隐私歌单" else "已设为公开歌单",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            Toast.makeText(context, "切换隐私状态失败，请稍后重试", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        )
    }

    if (showPlaylistEditDialog && activeDetailPlaylist != null) {
        PlaylistInfoEditDialog(
            playlist = activeDetailPlaylist,
            isSaving = isSavingPlaylistInfo,
            onDismiss = {
                if (!isSavingPlaylistInfo) showPlaylistEditDialog = false
            },
            onSave = { newName, newDesc, newTags, newCoverBytes ->
                isSavingPlaylistInfo = true
                scope.launch {
                    var finalCoverUrl = activeDetailPlaylist.coverImgUrl
                    var remoteOk = true
                    withContext(Dispatchers.IO) {
                        val cloudId = activeDetailPlaylist.ncmPlaylistId
                        if (activeDetailPlaylist.isCloudPlaylist && cloudId != null && cloudId > 0L) {
                            if (newCoverBytes != null && newCoverBytes.isNotEmpty()) {
                                val uploadResult = ncmApi.uploadPlaylistCover(
                                    playlistId = cloudId,
                                    imageBytes = newCoverBytes,
                                    fileName = "cover_${cloudId}.jpg"
                                )
                                val uploadedUrl = uploadResult.getOrNull()
                                if (uploadResult.isSuccess && !uploadedUrl.isNullOrBlank()) {
                                    finalCoverUrl = uploadedUrl
                                } else {
                                    remoteOk = false
                                }
                            }
                            val infoResult = ncmApi.updatePlaylistInfo(
                                playlistId = cloudId,
                                name = newName,
                                description = newDesc,
                                tags = newTags
                            )
                            if (infoResult.isFailure) remoteOk = false
                        } else if (newCoverBytes != null && newCoverBytes.isNotEmpty()) {
                            val coverDir = File(context.filesDir, "playlist_covers").apply { mkdirs() }
                            val outFile = File(coverDir, "${activeDetailPlaylist.id}_${System.currentTimeMillis()}.jpg")
                            runCatching {
                                FileOutputStream(outFile).use { it.write(newCoverBytes) }
                                finalCoverUrl = outFile.toURI().toString()
                            }
                        }
                    }
                    isSavingPlaylistInfo = false
                    if (remoteOk) {
                        val updated = playlistManager.updatePlaylistInfo(
                            playlistId = activeDetailPlaylist.id,
                            name = newName,
                            description = newDesc,
                            tags = newTags,
                            coverImgUrl = finalCoverUrl
                        )
                        if (updated != null && selectedPlaylistForDetail?.id == updated.id) {
                            selectedPlaylistForDetail = updated
                        }
                        showPlaylistEditDialog = false
                        Toast.makeText(context, "歌单信息已保存", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "同步歌单信息到云端失败，请检查网络或登录状态", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }

    if (showPlaylistSortSheet && activeDetailPlaylist != null) {
        PlaylistSortBottomSheet(
            playlist = activeDetailPlaylist,
            onDismiss = { showPlaylistSortSheet = false },
            onApplyQuickSort = { mode ->
                val updated = playlistManager.sortSongsInPlaylist(activeDetailPlaylist.id, mode)
                if (updated != null) {
                    if (selectedPlaylistForDetail?.id == updated.id) {
                        selectedPlaylistForDetail = updated
                    }
                    val cloudId = updated.ncmPlaylistId
                    if (updated.isCloudPlaylist && cloudId != null && cloudId > 0L) {
                        val trackIds = updated.songs.mapNotNull { it.id.toLongOrNull() }
                        scope.launch {
                            val orderResult = withContext(Dispatchers.IO) {
                                ncmApi.updatePlaylistTrackOrder(cloudId, trackIds)
                            }
                            Toast.makeText(
                                context,
                                if (orderResult.isSuccess) "已按「${mode.label}」排序并同步云端" else "本地已按「${mode.label}」排序（云端同步失败）",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    } else {
                        Toast.makeText(context, "已按「${mode.label}」排序", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onSaveCustomOrder = { reorderedSongs ->
                val updated = playlistManager.reorderSongsInPlaylist(activeDetailPlaylist.id, reorderedSongs)
                if (updated != null) {
                    if (selectedPlaylistForDetail?.id == updated.id) {
                        selectedPlaylistForDetail = updated
                    }
                    val cloudId = updated.ncmPlaylistId
                    if (updated.isCloudPlaylist && cloudId != null && cloudId > 0L) {
                        val trackIds = updated.songs.mapNotNull { it.id.toLongOrNull() }
                        scope.launch {
                            val orderResult = withContext(Dispatchers.IO) {
                                ncmApi.updatePlaylistTrackOrder(cloudId, trackIds)
                            }
                            Toast.makeText(
                                context,
                                if (orderResult.isSuccess) "歌单排序已保存并同步云端" else "本地排序已保存（云端同步失败）",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    } else {
                        Toast.makeText(context, "歌单排序已保存", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }

    if (showDownloadQueueSheet) {
        DownloadQueueStatusSheet(
            queueProgress = downloadQueueProgress,
            tasks = activeDownloadTasksMap.values.toList(),
            onDismiss = { showDownloadQueueSheet = false },
            onCancelTask = { songId -> audioDownloadManager.cancelTask(songId) },
            onCancelAll = { audioDownloadManager.cancelAllTasks() },
            onRetryFailed = { audioDownloadManager.retryFailedTasks() },
            onClearFailed = { audioDownloadManager.clearFailedTasks() }
        )
    }

    if (showProfileEditDialog) {
        UserProfileEditDialog(
            sessionManager = sessionManager,
            ncmApi = ncmApi,
            onDismiss = { showProfileEditDialog = false },
            onOpenLogin = {
                showProfileEditDialog = false
                showWebLoginScreen = true
            },
            onLogout = {
                sessionManager.clearSession()
                Toast.makeText(context, "已退出网易云登录", Toast.LENGTH_SHORT).show()
            }
        )
    }

    val pendingStartupUpdate by AppUpdateManager.pendingStartupUpdate.collectAsState()
    pendingStartupUpdate?.let { startupUpdate ->
        UpdateAvailableDialog(
            res = startupUpdate,
            onDismiss = { AppUpdateManager.dismissStartupUpdate() }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainTopAppBar(
    showRefresh: Boolean = false,
    onRefresh: () -> Unit = {},
    onSearch: () -> Unit,
    onSettings: () -> Unit
) {
    if (LocalGlasmioEnabled.current && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AmeGlasmioToolbarGroup {
                if (showRefresh) {
                    AmeGlasmioIconButton(
                        onClick = onRefresh,
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "刷新首页"
                    )
                }
                AmeGlasmioIconButton(
                    onClick = onSearch,
                    icon = Icons.Rounded.Search,
                    contentDescription = "搜索"
                )
                AmeGlasmioIconButton(
                    onClick = onSettings,
                    icon = Icons.Rounded.Settings,
                    contentDescription = "设置"
                )
            }
        }
    } else {
        TopAppBar(
            title = {},
            actions = {
                if (showRefresh) {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新首页")
                    }
                }
                IconButton(onClick = onSearch) {
                    Icon(Icons.Rounded.Search, contentDescription = "搜索")
                }
                IconButton(onClick = onSettings) {
                    Icon(Icons.Rounded.Settings, contentDescription = "设置")
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background
            )
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlaylistsView(
    playlists: List<CustomPlaylist>,
    playlistManager: PlaylistManager,
    sessionManager: UserSessionManager,
    isLoggedIn: Boolean,
    hasApi: Boolean,
    downloadQueueProgress: DownloadQueueProgress = DownloadQueueProgress(),
    onSelectPlaylist: (CustomPlaylist) -> Unit,
    onReSyncPlaylist: (CustomPlaylist) -> Unit,
    onCreatePlaylist: () -> Unit,
    onSyncCloudPlaylists: () -> Unit,
    onSyncPlaylistOrder: (List<Long>) -> Unit = {},
    onOpenProfileEdit: () -> Unit,
    onOpenLogin: () -> Unit,
    onOpenCloudDrive: () -> Unit = {},
    applyNavBarBottomInset: Boolean = false
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val loggedInProfile by sessionManager.userProfileState.collectAsState()
    val guestProfile by sessionManager.guestProfileState.collectAsState()
    val activeProfile = if (isLoggedIn && loggedInProfile != null) loggedInProfile!! else guestProfile
    val displayName = activeProfile.nickname.ifBlank { UserSessionManager.DEFAULT_GUEST_NICKNAME }
    val displayBio = activeProfile.signature.ifBlank {
        if (isLoggedIn) "这个人很懒，什么都没有写~" else UserSessionManager.DEFAULT_GUEST_SIGNATURE
    }

    val listState = rememberLazyListState()
    var selectedCategory by remember(isLoggedIn) {
        mutableStateOf(
            when {
                isLoggedIn -> PlaylistCategory.CREATED
                playlists.any { it.resolvedCategory == PlaylistCategory.CREATED } -> PlaylistCategory.CREATED
                else -> PlaylistCategory.AME
            }
        )
    }
    val categoryPlaylists = remember(playlists, selectedCategory) {
        val filtered = playlists.filter { it.resolvedCategory == selectedCategory }
        if (selectedCategory == PlaylistCategory.AME) {
            // 将「本地扫描文件夹」与「已下载音乐」分离置于 Ame 分类顶部固定顺序，其后为自定义本地歌单
            val localFolder = filtered.filter { it.ncmPlaylistId == PlaylistManager.LOCAL_FOLDER_PLAYLIST_ID }
            val downloaded = filtered.filter { it.ncmPlaylistId == PlaylistManager.DOWNLOADED_PLAYLIST_ID }
            val customLocal = filtered.filterNot { it.isSystemLocalPlaylist }
            localFolder + downloaded + customLocal
        } else {
            filtered
        }
    }
    var workingOrder by remember { mutableStateOf(categoryPlaylists) }
    var draggedPlaylistId by remember { mutableStateOf<String?>(null) }
    var draggedPlaylistPointerY by remember { mutableFloatStateOf(0f) }
    var draggedPlaylistGrabOffsetY by remember { mutableFloatStateOf(0f) }
    var suppressNextPlaylistClick by remember { mutableStateOf(false) }
    val playlistDragDensity = LocalDensity.current
    val playlistAutoScrollEdgePx = with(playlistDragDensity) { 88.dp.toPx() }
    val playlistAutoScrollMinSpeedPx = with(playlistDragDensity) { 260.dp.toPx() }
    val playlistAutoScrollMaxSpeedPx = with(playlistDragDensity) { 900.dp.toPx() }

    fun trySwapDraggedPlaylist(activeId: String) {
        val currentIdx = workingOrder.indexOfFirst { it.id == activeId }
        val visibleItems = listState.layoutInfo.visibleItemsInfo
        val draggedInfo = visibleItems.firstOrNull { it.key == "playlist_$activeId" }
        if (currentIdx < 0 || draggedInfo == null) return

        val desiredTop = draggedPlaylistPointerY - draggedPlaylistGrabOffsetY
        val draggedCenterY = desiredTop + draggedInfo.size / 2f
        var swapped = false

        if (currentIdx < workingOrder.lastIndex) {
            val nextId = workingOrder[currentIdx + 1].id
            val nextInfo = visibleItems.firstOrNull { it.key == "playlist_$nextId" }
            if (nextInfo != null && draggedCenterY > nextInfo.offset + nextInfo.size / 2f) {
                workingOrder = moveListItem(workingOrder, currentIdx, currentIdx + 1)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                swapped = true
            }
        }
        if (!swapped && currentIdx > 0) {
            val prevId = workingOrder[currentIdx - 1].id
            val prevInfo = visibleItems.firstOrNull { it.key == "playlist_$prevId" }
            if (prevInfo != null && draggedCenterY < prevInfo.offset + prevInfo.size / 2f) {
                workingOrder = moveListItem(workingOrder, currentIdx, currentIdx - 1)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }

    val latestCommitPlaylistOrder by rememberUpdatedState(newValue = {
        val finalIds = workingOrder.map { it.id }
        val orderChanged = finalIds != categoryPlaylists.map { it.id }
        val cloudIdsToSync = if (
            orderChanged &&
            (selectedCategory == PlaylistCategory.CREATED || selectedCategory == PlaylistCategory.SUBSCRIBED_PLAYLIST)
        ) {
            workingOrder.mapNotNull { it.ncmPlaylistId?.takeIf { id -> id > 0L } }
        } else {
            emptyList()
        }
        draggedPlaylistId = null
        draggedPlaylistPointerY = 0f
        draggedPlaylistGrabOffsetY = 0f
        playlistManager.setPlaylistOrder(finalIds, persistAsync = true)
        if (cloudIdsToSync.size >= 2) {
            onSyncPlaylistOrder(cloudIdsToSync)
        }
    })

    LaunchedEffect(draggedPlaylistId) {
        val activeId = draggedPlaylistId ?: return@LaunchedEffect
        var lastFrameNanos = 0L
        while (isActive && draggedPlaylistId == activeId) {
            val frameTimeNanos = withFrameNanos { it }
            val dtSeconds = if (lastFrameNanos == 0L) {
                0.016f
            } else {
                ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
            }
            lastFrameNanos = frameTimeNanos

            val layoutInfo = listState.layoutInfo
            val draggedInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == "playlist_$activeId" }
            if (draggedInfo != null) {
                val desiredTop = draggedPlaylistPointerY - draggedPlaylistGrabOffsetY
                val speedPxPerSec = computeDragAutoScrollSpeed(
                    itemTop = desiredTop,
                    itemBottom = desiredTop + draggedInfo.size,
                    viewportStart = layoutInfo.viewportStartOffset,
                    viewportEnd = layoutInfo.viewportEndOffset,
                    beforeContentPadding = layoutInfo.beforeContentPadding,
                    afterContentPadding = layoutInfo.afterContentPadding,
                    edgeThresholdPx = playlistAutoScrollEdgePx,
                    minSpeedPxPerSec = playlistAutoScrollMinSpeedPx,
                    maxSpeedPxPerSec = playlistAutoScrollMaxSpeedPx
                )
                if (speedPxPerSec != 0f) {
                    val consumed = listState.scrollBy(speedPxPerSec * dtSeconds)
                    if (consumed != 0f) {
                        trySwapDraggedPlaylist(activeId)
                    }
                }
            }
        }
    }

    // 仅在非拖动状态下同步当前分类歌单列表变更，避免拖动过程中打断实时顺序
    LaunchedEffect(categoryPlaylists, draggedPlaylistId) {
        if (draggedPlaylistId == null) {
            workingOrder = categoryPlaylists
        }
    }

    // 歌单栏与管理模式切换过渡动画（500ms 平滑缓出曲线）
    val playlistTransitionDurationMs = 500
    val playlistSmoothEasing = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
    var previousCategoryIndex by remember {
        mutableIntStateOf(PlaylistCategory.entries.indexOf(selectedCategory).coerceAtLeast(0))
    }
    val categorySlideProgress = remember { Animatable(0f) }

    LaunchedEffect(selectedCategory) {
        val targetIdx = PlaylistCategory.entries.indexOf(selectedCategory).coerceAtLeast(0)
        if (targetIdx != previousCategoryIndex) {
            val direction = if (targetIdx > previousCategoryIndex) 1f else -1f
            previousCategoryIndex = targetIdx
            categorySlideProgress.snapTo(direction)
            categorySlideProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = playlistTransitionDurationMs,
                    easing = playlistSmoothEasing
                )
            )
        }
    }

    // 歌单管理与多选状态（独立于已选数量，避免进入管理模式时强制勾选第一个歌单）
    var isPlaylistManageMode by remember { mutableStateOf(false) }
    var selectedPlaylistIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var playlistPendingDelete by remember { mutableStateOf<CustomPlaylist?>(null) }

    // 清理已不存在的选中 ID；歌单列表为空时退出管理模式
    LaunchedEffect(playlists) {
        val validIds = playlists.map { it.id }.toSet()
        if (selectedPlaylistIds.any { it !in validIds }) {
            selectedPlaylistIds = selectedPlaylistIds.intersect(validIds)
        }
        if (playlistPendingDelete != null && playlistPendingDelete!!.id !in validIds) {
            playlistPendingDelete = null
        }
        if (validIds.isEmpty()) {
            isPlaylistManageMode = false
            selectedPlaylistIds = emptySet()
        }
    }

    BackHandler(enabled = isPlaylistManageMode) {
        isPlaylistManageMode = false
        selectedPlaylistIds = emptySet()
    }

    fun togglePlaylistSelect(id: String) {
        isPlaylistManageMode = true
        selectedPlaylistIds = if (id in selectedPlaylistIds) {
            selectedPlaylistIds - id
        } else {
            selectedPlaylistIds + id
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .wrapContentWidth(Alignment.CenterHorizontally)
            .widthIn(max = 840.dp)
    ) {
        LazyColumn(
            state = listState,
            userScrollEnabled = draggedPlaylistId == null,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
                .pointerInput(selectedCategory) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { startOffset ->
                            val layoutInfo = listState.layoutInfo
                            val touchYInList = startOffset.y + layoutInfo.viewportStartOffset
                            val hitInfo = layoutInfo.visibleItemsInfo.firstOrNull { info ->
                                touchYInList >= info.offset && touchYInList <= info.offset + info.size
                            }
                            val hitKey = hitInfo?.key as? String
                            val hitPlaylist = if (hitKey != null && hitKey.startsWith("playlist_")) {
                                val pid = hitKey.removePrefix("playlist_")
                                workingOrder.firstOrNull { it.id == pid }
                            } else null
                            if (hitInfo != null && hitPlaylist != null) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                suppressNextPlaylistClick = true
                                draggedPlaylistId = hitPlaylist.id
                                draggedPlaylistPointerY = touchYInList
                                draggedPlaylistGrabOffsetY = touchYInList - hitInfo.offset
                            }
                        },
                        onDrag = { change, _ ->
                            val activeId = draggedPlaylistId ?: return@detectDragGesturesAfterLongPress
                            change.consume()
                            val touchYInList = change.position.y + listState.layoutInfo.viewportStartOffset
                            draggedPlaylistPointerY = touchYInList
                            trySwapDraggedPlaylist(activeId)
                        },
                        onDragEnd = {
                            if (draggedPlaylistId != null) {
                                latestCommitPlaylistOrder()
                            }
                            scope.launch {
                                withFrameNanos { }
                                suppressNextPlaylistClick = false
                            }
                        },
                        onDragCancel = {
                            if (draggedPlaylistId != null) {
                                latestCommitPlaylistOrder()
                            }
                            scope.launch {
                                withFrameNanos { }
                                suppressNextPlaylistClick = false
                            }
                        }
                    )
                },
            contentPadding = PaddingValues(
                top = 8.dp,
                bottom = (if (applyNavBarBottomInset) {
                    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                } else {
                    0.dp
                }) + 104.dp
            )
        ) {
            // ── 顶部个人信息区（参考 Spotify 个人页排版，保留本应用 Material3 设计语言） ──
            item(key = "my_profile_header") {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp)
                        .testTag("my_profile_header_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(80.dp)
                                    .clip(CircleShape)
                                    .clickable { onOpenProfileEdit() }
                                    .testTag("my_profile_avatar")
                            ) {
                                UserAvatarImage(
                                    avatarUrl = activeProfile.avatarUrl,
                                    contentDescription = "用户头像",
                                    modifier = Modifier.fillMaxSize(),
                                    cacheBustKey = "${activeProfile.avatarUrl}_${activeProfile.nickname}"
                                )
                            }

                            Spacer(modifier = Modifier.width(16.dp))

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onOpenProfileEdit() }
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = displayName,
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .testTag("my_profile_nickname")
                                    )
                                    if (isLoggedIn && activeProfile.level > 0) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                                        ) {
                                            Text(
                                                text = "Lv.${activeProfile.level}",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                // 将 Spotify 参考图中的关注/关注者位置修改为用户个人简介
                                Text(
                                    text = displayBio,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("my_profile_signature")
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FilledTonalButton(
                                onClick = onOpenProfileEdit,
                                shapes = ButtonDefaults.shapes(),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .heightIn(min = 34.dp)
                                    .testTag("btn_my_edit_profile_pill")
                            ) {
                                Icon(
                                    Icons.Rounded.Edit,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("编辑资料", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }

                            if (isLoggedIn && hasApi) {
                                FilledTonalButton(
                                    onClick = onOpenCloudDrive,
                                    shapes = ButtonDefaults.shapes(),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .heightIn(min = 34.dp)
                                        .testTag("btn_my_cloud_drive")
                                ) {
                                    Icon(
                                        Icons.Rounded.Cloud,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("音乐云盘", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            } else if (!isLoggedIn && hasApi) {
                                FilledTonalButton(
                                    onClick = onOpenLogin,
                                    shape = RoundedCornerShape(20.dp),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .heightIn(min = 34.dp)
                                        .testTag("btn_my_login_netease")
                                ) {
                                    Icon(
                                        Icons.Rounded.Login,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("登录网易云", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }

            // ── 歌单列上方栏（将新建歌单与同步云端歌单移动至此，紧邻右侧管理区） ──
            item(key = "my_playlists_section_header") {
                AnimatedContent(
                    targetState = isPlaylistManageMode,
                    transitionSpec = {
                        val enterOffset = if (targetState) { fullWidth: Int -> fullWidth / 4 } else { fullWidth: Int -> -fullWidth / 4 }
                        val exitOffset = if (targetState) { fullWidth: Int -> -fullWidth / 4 } else { fullWidth: Int -> fullWidth / 4 }
                        (slideInHorizontally(
                            animationSpec = tween(playlistTransitionDurationMs, easing = playlistSmoothEasing),
                            initialOffsetX = enterOffset
                        ) + fadeIn(
                            animationSpec = tween(playlistTransitionDurationMs, easing = playlistSmoothEasing)
                        )).togetherWith(
                            slideOutHorizontally(
                                animationSpec = tween(playlistTransitionDurationMs, easing = playlistSmoothEasing),
                                targetOffsetX = exitOffset
                            ) + fadeOut(
                                animationSpec = tween(playlistTransitionDurationMs, easing = playlistSmoothEasing)
                            )
                        ).using(
                            SizeTransform(clip = false) { _, _ ->
                                tween(playlistTransitionDurationMs, easing = playlistSmoothEasing)
                            }
                        )
                    },
                    label = "PlaylistManageHeaderTransition"
                ) { inManageMode ->
                if (inManageMode) {
                    val allSelected = workingOrder.isNotEmpty() && selectedPlaylistIds.size == workingOrder.size
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp)
                            .testTag("playlist_multi_select_bar")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        isPlaylistManageMode = false
                                        selectedPlaylistIds = emptySet()
                                    },
                                    modifier = Modifier
                                        .size(36.dp)
                                        .testTag("btn_exit_playlist_multi_select")
                                ) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = "取消多选",
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                                Text(
                                    text = "已选 ${selectedPlaylistIds.size} 个歌单",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                TextButton(
                                    onClick = {
                                        selectedPlaylistIds = if (allSelected) {
                                            emptySet()
                                        } else {
                                            workingOrder.map { it.id }.toSet()
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(if (allSelected) "取消全选" else "全选", fontSize = 12.sp)
                                }
                                FilledTonalButton(
                                    onClick = { showBatchDeleteConfirm = true },
                                    enabled = selectedPlaylistIds.isNotEmpty(),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = MaterialTheme.colorScheme.errorContainer,
                                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .heightIn(min = 34.dp)
                                        .testTag("btn_batch_delete_playlists")
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "批量删除歌单",
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("删除", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "歌单",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (workingOrder.isNotEmpty()) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "${workingOrder.size}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // 对应参考图片“設定”左侧空间：同步云端歌单 + 新建歌单 + 管理提示
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (hasApi && isLoggedIn) {
                                IconButton(
                                    onClick = onSyncCloudPlaylists,
                                    modifier = Modifier.testTag("btn_my_sync_cloud_playlists")
                                ) {
                                    Icon(
                                        Icons.Rounded.CloudSync,
                                        contentDescription = "同步云端歌单",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            IconButton(
                                onClick = onCreatePlaylist,
                                modifier = Modifier.testTag("btn_my_create_playlist")
                            ) {
                                Icon(
                                    Icons.Rounded.Add,
                                    contentDescription = "新建歌单",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (workingOrder.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        isPlaylistManageMode = true
                                        selectedPlaylistIds = emptySet()
                                    },
                                    modifier = Modifier.testTag("btn_my_manage_playlists")
                                ) {
                                    Icon(
                                        Icons.Rounded.Tune,
                                        contentDescription = "管理歌单",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
                }
            }

            // ── 歌单分类切换栏（位于“歌单”交互按钮栏下方、歌单列表上方） ──
            item(key = "my_playlists_category_tabs") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 8.dp)
                        .testTag("playlist_category_switch_bar")
                ) {
                    val categories = PlaylistCategory.entries
                    val selectedIndex = categories.indexOf(selectedCategory).coerceAtLeast(0)
                    val tabSpacing = 4.dp
                    val tabHeight = 36.dp
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp)
                    ) {
                        val tabWidth = ((maxWidth - tabSpacing * (categories.size - 1)) / categories.size)
                            .coerceAtLeast(0.dp)
                        val indicatorOffsetX by animateDpAsState(
                            targetValue = (tabWidth + tabSpacing) * selectedIndex,
                            animationSpec = tween(
                                durationMillis = playlistTransitionDurationMs,
                                easing = playlistSmoothEasing
                            ),
                            label = "PlaylistCategoryIndicatorOffset"
                        )

                        // 平滑滑动的选中胶囊背景指示器
                        Box(
                            modifier = Modifier
                                .offset(x = indicatorOffsetX)
                                .width(tabWidth)
                                .height(tabHeight)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer)
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(tabSpacing),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            categories.forEach { category ->
                                val isSelected = selectedCategory == category
                                val labelColor by animateColorAsState(
                                    targetValue = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    animationSpec = tween(
                                        durationMillis = playlistTransitionDurationMs,
                                        easing = playlistSmoothEasing
                                    ),
                                    label = "PlaylistCategoryLabelColor_${category.name}"
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(tabHeight)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            if (selectedCategory != category) {
                                                selectedCategory = category
                                                selectedPlaylistIds = emptySet()
                                            }
                                        }
                                        .testTag("playlist_category_tab_${category.name}"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = category.displayLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = labelColor,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (workingOrder.isEmpty()) {
                item(key = "my_playlists_empty") {
                    val emptyText = when (selectedCategory) {
                        PlaylistCategory.CREATED -> "暂无创建的云端歌单"
                        PlaylistCategory.SUBSCRIBED_PLAYLIST -> "暂无收藏的云端歌单"
                        PlaylistCategory.SUBSCRIBED_ALBUM -> "暂无收藏的云端专辑"
                        PlaylistCategory.AME -> "尚未创建任何本地歌单"
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 64.dp)
                            .graphicsLayer {
                                val progress = categorySlideProgress.value
                                translationX = progress * 56.dp.toPx()
                                alpha = (1f - kotlin.math.abs(progress) * 0.65f).coerceIn(0f, 1f)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            emptyText,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                    }
                }
            } else {
                itemsIndexed(workingOrder, key = { _, p -> "playlist_${p.id}" }) { _, playlist ->
                    val isDraggingThis = draggedPlaylistId == playlist.id
                    val isSelectedThis = playlist.id in selectedPlaylistIds
                    val elevationDp by animateDpAsState(
                        targetValue = if (isDraggingThis) 14.dp else 0.dp,
                        label = "PlaylistDragElevation"
                    )
                    val scale by animateFloatAsState(
                        targetValue = if (isDraggingThis) 1.03f else 1f,
                        label = "PlaylistDragScale"
                    )

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                            .zIndex(if (isDraggingThis) 10f else 0f)
                            .graphicsLayer {
                                val slideProgress = categorySlideProgress.value
                                translationX = if (isDraggingThis) 0f else slideProgress * 56.dp.toPx()
                                translationY = if (isDraggingThis) {
                                    val draggedInfo = listState.layoutInfo.visibleItemsInfo
                                        .firstOrNull { it.key == "playlist_${playlist.id}" }
                                    if (draggedInfo != null) {
                                        computeDraggedItemTranslationY(
                                            pointerYInList = draggedPlaylistPointerY,
                                            grabOffsetInItem = draggedPlaylistGrabOffsetY,
                                            currentItemOffset = draggedInfo.offset
                                        )
                                    } else 0f
                                } else 0f
                                alpha = if (isDraggingThis) 1f else (1f - kotlin.math.abs(slideProgress) * 0.65f).coerceIn(0f, 1f)
                                scaleX = scale
                                scaleY = scale
                            }
                            .clickable {
                                if (suppressNextPlaylistClick) {
                                    suppressNextPlaylistClick = false
                                    return@clickable
                                }
                                if (isPlaylistManageMode) {
                                    togglePlaylistSelect(playlist.id)
                                } else {
                                    onSelectPlaylist(playlist)
                                }
                            }
                            .testTag("my_playlist_card_${playlist.id}"),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = animateColorAsState(
                                targetValue = when {
                                    isDraggingThis -> MaterialTheme.colorScheme.surfaceContainerHighest
                                    isSelectedThis -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.62f)
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                },
                                animationSpec = tween(playlistTransitionDurationMs, easing = playlistSmoothEasing),
                                label = "PlaylistCardColor_${playlist.id}"
                            ).value,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // 点击歌单封面缩略图触发/切换多选
                            Box(
                                modifier = Modifier
                                    .size(50.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        togglePlaylistSelect(playlist.id)
                                    }
                                    .testTag("playlist_cover_select_${playlist.id}"),
                                contentAlignment = Alignment.Center
                            ) {
                                if (!playlist.coverImgUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = playlist.coverImgUrl,
                                        contentDescription = "选择歌单 ${playlist.name}",
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.QueueMusic,
                                        contentDescription = "选择歌单 ${playlist.name}",
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }

                                androidx.compose.animation.AnimatedVisibility(
                                    visible = isSelectedThis,
                                    enter = fadeIn(tween(playlistTransitionDurationMs, easing = playlistSmoothEasing)) +
                                        scaleIn(tween(playlistTransitionDurationMs, easing = playlistSmoothEasing), initialScale = 0.72f),
                                    exit = fadeOut(tween(playlistTransitionDurationMs, easing = playlistSmoothEasing)) +
                                        scaleOut(tween(playlistTransitionDurationMs, easing = playlistSmoothEasing), targetScale = 0.72f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Rounded.Check,
                                            contentDescription = "已选中",
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.width(14.dp))

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .animateContentSize(
                                        animationSpec = tween(
                                            durationMillis = playlistTransitionDurationMs,
                                            easing = playlistSmoothEasing
                                        )
                                    )
                            ) {
                                Text(
                                    playlist.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "${playlist.songs.size} 首歌曲",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    val badgeLabel = when {
                                        playlist.ncmPlaylistId == PlaylistManager.LOCAL_FOLDER_PLAYLIST_ID -> "本地"
                                        playlist.ncmPlaylistId == PlaylistManager.DOWNLOADED_PLAYLIST_ID -> "离线"
                                        playlist.isCloudAlbum -> "专辑"
                                        playlist.isCloudPlaylist -> "云端"
                                        else -> null
                                    }
                                    if (badgeLabel != null) {
                                        val isLocalBadge = playlist.isSystemLocalPlaylist
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = if (isLocalBadge) {
                                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                            } else {
                                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                                            },
                                            contentColor = if (isLocalBadge) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSecondaryContainer
                                            }
                                        ) {
                                            Text(
                                                text = badgeLabel,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                if (playlist.ncmPlaylistId == PlaylistManager.DOWNLOADED_PLAYLIST_ID && downloadQueueProgress.hasAnyTasks) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = if (downloadQueueProgress.hasActiveTasks) {
                                            downloadQueueProgress.formatSummary()
                                        } else {
                                            "下载失败 ${downloadQueueProgress.failedCount} 首"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            AnimatedContent(
                                targetState = isPlaylistManageMode,
                                transitionSpec = {
                                    val enterX = if (targetState) { w: Int -> w / 2 } else { w: Int -> -w / 2 }
                                    val exitX = if (targetState) { w: Int -> -w / 2 } else { w: Int -> w / 2 }
                                    (slideInHorizontally(
                                        animationSpec = tween(playlistTransitionDurationMs, easing = playlistSmoothEasing),
                                        initialOffsetX = enterX
                                    ) + fadeIn(
                                        animationSpec = tween(playlistTransitionDurationMs, easing = playlistSmoothEasing)
                                    )).togetherWith(
                                        slideOutHorizontally(
                                            animationSpec = tween(playlistTransitionDurationMs, easing = playlistSmoothEasing),
                                            targetOffsetX = exitX
                                        ) + fadeOut(
                                            animationSpec = tween(playlistTransitionDurationMs, easing = playlistSmoothEasing)
                                        )
                                    ).using(
                                        SizeTransform(clip = false) { _, _ ->
                                            tween(playlistTransitionDurationMs, easing = playlistSmoothEasing)
                                        }
                                    )
                                },
                                label = "PlaylistCardTrailingTransition_${playlist.id}"
                            ) { inManageMode ->
                                if (!inManageMode) {
                                    val canResync = playlist.ncmPlaylistId == PlaylistManager.LOCAL_FOLDER_PLAYLIST_ID ||
                                        ((playlist.isCloudPlaylist || playlist.isCloudAlbum) && hasApi && isLoggedIn)
                                    if (canResync) {
                                        IconButton(onClick = { onReSyncPlaylist(playlist) }) {
                                            Icon(
                                                Icons.Rounded.Sync,
                                                contentDescription = "重新同步",
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    } else {
                                        Spacer(modifier = Modifier.size(0.dp))
                                    }
                                } else {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = { playlistPendingDelete = playlist },
                                            modifier = Modifier.testTag("btn_delete_playlist_${playlist.id}")
                                        ) {
                                            Icon(
                                                Icons.Rounded.DeleteOutline,
                                                contentDescription = "删除歌单",
                                                tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
                                            )
                                        }
                                        Checkbox(
                                            checked = isSelectedThis,
                                            onCheckedChange = { togglePlaylistSelect(playlist.id) },
                                            modifier = Modifier.testTag("checkbox_select_playlist_${playlist.id}")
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

    val targetDeletePlaylist = playlistPendingDelete
    if (targetDeletePlaylist != null) {
        AlertDialog(
            onDismissRequest = { playlistPendingDelete = null },
            title = { Text("删除歌单", fontWeight = FontWeight.ExtraBold) },
            text = {
                Text("确定要删除歌单「${targetDeletePlaylist.name}」吗？（仅移除本地列表中的歌单，不会删除云端账号数据）")
            },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = "确认删除",
                            style = ExpressiveButtonStyle.FILLED,
                            onClick = {
                                playlistManager.deletePlaylist(targetDeletePlaylist.id)
                                selectedPlaylistIds = selectedPlaylistIds - targetDeletePlaylist.id
                                playlistPendingDelete = null
                                Toast.makeText(context, "已删除歌单「${targetDeletePlaylist.name}」", Toast.LENGTH_SHORT).show()
                            }
                        ),
                        AdaptiveButtonSpec(
                            text = "取消",
                            style = ExpressiveButtonStyle.TONAL,
                            onClick = { playlistPendingDelete = null }
                        )
                    )
                )
            }
        )
    }

    if (showBatchDeleteConfirm && selectedPlaylistIds.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text("删除歌单", fontWeight = FontWeight.ExtraBold) },
            text = {
                Text("确定要删除选中的 ${selectedPlaylistIds.size} 个歌单吗？（仅移除本地列表中的歌单，不会删除云端账号数据）")
            },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = "确认删除",
                            style = ExpressiveButtonStyle.FILLED,
                            onClick = {
                                val removed = playlistManager.deletePlaylists(selectedPlaylistIds)
                                selectedPlaylistIds = emptySet()
                                isPlaylistManageMode = false
                                showBatchDeleteConfirm = false
                                Toast.makeText(context, "已删除 $removed 个歌单", Toast.LENGTH_SHORT).show()
                            }
                        ),
                        AdaptiveButtonSpec(
                            text = "取消",
                            style = ExpressiveButtonStyle.TONAL,
                            onClick = { showBatchDeleteConfirm = false }
                        )
                    )
                )
            }
        )
    }
}

@Composable
private fun EmptyState(onOpenFiles: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            painter = androidx.compose.ui.res.painterResource(id = Akari.NCM.player.R.drawable.ic_ame_status),
            contentDescription = null,
            modifier = Modifier.size(80.dp),
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            "暂无正在播放的音乐",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            "导入 NCM 或本地音频文件即可开始播放",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
        )
        Spacer(modifier = Modifier.height(24.dp))
        FilledTonalButton(onClick = onOpenFiles) {
            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("打开文件")
        }
    }
}

internal data class ReorderableTrackEntry(
    val stableKey: String,
    val song: PlayableMediaDTO
)

internal fun buildReorderableTrackEntries(songs: List<PlayableMediaDTO>): List<ReorderableTrackEntry> {
    val occurrenceMap = HashMap<String, Int>(songs.size)
    return songs.map { dto ->
        val baseKey = "${dto.id}_${dto.uri.orEmpty()}"
        val count = occurrenceMap.getOrDefault(baseKey, 0)
        occurrenceMap[baseKey] = count + 1
        ReorderableTrackEntry(
            stableKey = "${baseKey}#$count",
            song = dto
        )
    }
}

internal fun canReorderPlaylistTracks(
    playlist: CustomPlaylist,
    hasApi: Boolean,
    isLoggedIn: Boolean,
    inPlaylistSearchQuery: String,
    showMatchStatusPreference: Boolean,
    matchFilterMode: Int
): Boolean {
    if (playlist.isSystemLocalPlaylist || playlist.songs.size <= 1) return false
    if (inPlaylistSearchQuery.isNotBlank()) return false
    if (showMatchStatusPreference && matchFilterMode != 0) return false
    val isCloudCreatedEditable = playlist.isCloudPlaylist &&
        !playlist.isCloudAlbum &&
        playlist.resolvedCategory == PlaylistCategory.CREATED
    val isLocalCustomEditable = !playlist.isCloudPlaylist && !playlist.isCloudAlbum
    return (isCloudCreatedEditable && hasApi && isLoggedIn) || isLocalCustomEditable
}

internal fun <T> moveListItem(items: List<T>, fromIndex: Int, toIndex: Int): List<T> {
    if (fromIndex !in items.indices || toIndex !in items.indices || fromIndex == toIndex) return items
    val mutable = items.toMutableList()
    val moved = mutable.removeAt(fromIndex)
    mutable.add(toIndex, moved)
    return mutable
}

internal fun computeDragAutoScrollSpeed(
    itemTop: Float,
    itemBottom: Float,
    viewportStart: Int,
    viewportEnd: Int,
    beforeContentPadding: Int,
    afterContentPadding: Int,
    edgeThresholdPx: Float,
    minSpeedPxPerSec: Float,
    maxSpeedPxPerSec: Float
): Float {
    if (edgeThresholdPx <= 0f) return 0f
    val topTrigger = viewportStart + beforeContentPadding + edgeThresholdPx
    val bottomTrigger = viewportEnd - afterContentPadding - edgeThresholdPx
    if (bottomTrigger <= topTrigger) return 0f
    return when {
        itemBottom > bottomTrigger -> {
            val overshoot = ((itemBottom - bottomTrigger) / edgeThresholdPx).coerceIn(0f, 1.5f)
            minSpeedPxPerSec + (maxSpeedPxPerSec - minSpeedPxPerSec) * overshoot
        }
        itemTop < topTrigger -> {
            val overshoot = ((topTrigger - itemTop) / edgeThresholdPx).coerceIn(0f, 1.5f)
            -(minSpeedPxPerSec + (maxSpeedPxPerSec - minSpeedPxPerSec) * overshoot)
        }
        else -> 0f
    }
}

internal fun computeDraggedItemTranslationY(
    pointerYInList: Float,
    grabOffsetInItem: Float,
    currentItemOffset: Int
): Float = (pointerYInList - grabOffsetInItem) - currentItemOffset

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongItem(
    media: PlayableMedia,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    isLocalMatch: Boolean = false,
    matchedLyric: String? = (media as? PlayableMedia.Online)?.matchedLyric,
    isMultiSelectMode: Boolean = false,
    isSelected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
    onActionClick: (() -> Unit)? = null,
    canDragReorder: Boolean = false,
    isDragging: Boolean = false,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val itemModifier = if (onLongClick != null) {
        modifier.combinedClickable(
            onClick = onClick,
            onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongClick()
            }
        )
    } else {
        modifier.clickable(onClick = onClick)
    }

    val itemContainerColor by animateColorAsState(
        targetValue = when {
            isDragging -> MaterialTheme.colorScheme.surfaceContainerHighest
            isMultiSelectMode && isSelected -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.42f)
            else -> MaterialTheme.colorScheme.surface
        },
        animationSpec = tween(260, easing = FastOutSlowInEasing),
        label = "SongItemContainerColor"
    )

    ListItem(
        colors = ListItemDefaults.colors(
            containerColor = itemContainerColor
        ),
        headlineContent = {
            Text(
                media.displayTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isCurrentTrack) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (isCurrentTrack) FontWeight.Bold else FontWeight.Normal
            )
        },
        supportingContent = {
            Column {
                Text(
                    "${media.artist}${if (media.album.isNotBlank()) "  ·  ${media.album}" else ""}",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!matchedLyric.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        "💬 $matchedLyric",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                        fontSize = 11.sp
                    )
                }
            }
        },
        leadingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = isMultiSelectMode,
                    enter = fadeIn(tween(240)) + expandHorizontally(tween(260, easing = FastOutSlowInEasing)),
                    exit = fadeOut(tween(180)) + shrinkHorizontally(tween(220, easing = FastOutSlowInEasing))
                ) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { onClick() },
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .testTag("song_select_checkbox_${media.id}")
                    )
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    if (media.coverUrl != null) {
                        AsyncImage(
                            model = media.coverUrl,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(
                            painter = androidx.compose.ui.res.painterResource(id = Akari.NCM.player.R.drawable.ic_ame_status),
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (isLocalMatch) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(2.dp)
                                .size(14.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = "本地匹配",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(10.dp)
                            )
                        }
                    }

                    if (isCurrentTrack && isPlaying) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.Equalizer,
                                contentDescription = "正在播放",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    } else if (isCurrentTrack) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.Pause,
                                contentDescription = "已暂停",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = isMultiSelectMode && canDragReorder,
                    enter = fadeIn(tween(240)) + expandHorizontally(tween(260, easing = FastOutSlowInEasing)),
                    exit = fadeOut(tween(180)) + shrinkHorizontally(tween(220, easing = FastOutSlowInEasing))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DragHandle,
                        contentDescription = "长按拖动排序",
                        tint = if (isDragging) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                        },
                        modifier = Modifier
                            .padding(horizontal = 8.dp)
                            .size(22.dp)
                            .testTag("song_drag_handle_${media.id}")
                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = !isMultiSelectMode && onActionClick != null,
                    enter = fadeIn(tween(240)) + expandHorizontally(tween(260, easing = FastOutSlowInEasing)),
                    exit = fadeOut(tween(180)) + shrinkHorizontally(tween(220, easing = FastOutSlowInEasing))
                ) {
                    IconButton(onClick = { onActionClick?.invoke() }) {
                        Icon(
                            Icons.Rounded.MoreVert,
                            contentDescription = "歌曲操作",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        modifier = itemModifier
    )
}

@Composable
private fun MiniPlayerBar(
    media: PlayableMedia?,
    isPlaying: Boolean,
    positionMsFlow: kotlinx.coroutines.flow.StateFlow<Long>,
    durationMs: Long,
    onTogglePlayPause: () -> Unit,
    onClick: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onQueueClick: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val hasMedia = media != null

    val isDarkTheme = rememberIsDarkTheme()
    val colorVariant by ThemePrefs.colorVariantFlow.collectAsState()
    val contrastLevel by ThemePrefs.contrastLevelFlow.collectAsState()
    val fallbackAccentInt by ThemePrefs.accentColorFlow.collectAsState()
    val defaultSeedColor = remember(fallbackAccentInt) { Color(fallbackAccentInt.toInt()) }

    var extractedSeedColor by remember { mutableStateOf(defaultSeedColor) }

    LaunchedEffect(media?.id, media?.coverUrl, defaultSeedColor) {
        val url = media?.coverUrl
        if (!url.isNullOrEmpty()) {
            val seed = withTimeoutOrNull(650) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val request = ImageRequest.Builder(context)
                            .data(url)
                            .allowHardware(false)
                            .size(96, 96)
                            .build()
                        val result = context.imageLoader.execute(request)
                        val bmp = (result.drawable as? BitmapDrawable)?.bitmap
                        if (bmp != null) {
                            extractSeedColorFromBitmap(bmp, defaultSeedColor)
                        } else null
                    }.getOrNull()
                }
            }
            extractedSeedColor = seed ?: defaultSeedColor
        } else {
            extractedSeedColor = defaultSeedColor
        }
    }

    val animatedSeedColor by animateColorAsState(
        targetValue = extractedSeedColor,
        animationSpec = tween(420, easing = FastOutSlowInEasing),
        label = "MiniPlayerCoverSeedColor"
    )

    val coverScheme = remember(animatedSeedColor, isDarkTheme, colorVariant, contrastLevel) {
        buildExpressiveColorScheme(
            seedColor = animatedSeedColor,
            darkTheme = isDarkTheme,
            variant = colorVariant,
            contrastLevel = contrastLevel,
            useMaterialBackground = true
        )
    }

    // 未播放部分色彩：使用歌曲封面 Material 取色的背景色
    val targetUnplayedBgColor = remember(coverScheme, isDarkTheme) {
        if (isDarkTheme) {
            coverScheme.surfaceContainerHigh
        } else {
            coverScheme.surfaceContainerHigh
        }
    }

    // 已播放部分色彩：使用歌曲封面的 Material 取色结果，并与未播放背景色拉开清晰层次
    val targetPlayedFillColor = remember(coverScheme, targetUnplayedBgColor, isDarkTheme) {
        val rawFill = if (isDarkTheme) {
            blend(coverScheme.primaryContainer, coverScheme.primary, 0.36f)
        } else {
            blend(coverScheme.primaryContainer, coverScheme.primary, 0.32f)
        }
        ensureContrast(
            foreground = rawFill,
            background = targetUnplayedBgColor,
            minRatio = 1.42f,
            preferChroma = true
        )
    }

    // 分别针对已播放端与未播放端背景计算高对比度前景色，允许同一文字/图标被进度条分割为两种颜色
    val targetPlayedPrimaryColor = remember(coverScheme, targetPlayedFillColor, contrastLevel) {
        ensureContrast(
            coverScheme.onPrimaryContainer,
            targetPlayedFillColor,
            maxOf(contrastLevel.minTextContrast, 4.5f),
            preferChroma = false
        )
    }
    val targetPlayedSecondaryColor = remember(coverScheme, targetPlayedFillColor, targetPlayedPrimaryColor, contrastLevel) {
        val softCandidate = blend(targetPlayedPrimaryColor, targetPlayedFillColor, 0.18f)
        ensureContrast(
            softCandidate,
            targetPlayedFillColor,
            maxOf(contrastLevel.minTextContrast * 0.88f, 4.5f),
            preferChroma = false
        )
    }

    val isGlasmioActive = LocalGlasmioEnabled.current && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val themeBackgroundColor = MaterialTheme.colorScheme.background

    val targetUnplayedPrimaryColor = remember(coverScheme, targetUnplayedBgColor, themeBackgroundColor, contrastLevel, isGlasmioActive) {
        val surfaces = if (isGlasmioActive) listOf(targetUnplayedBgColor, themeBackgroundColor) else listOf(targetUnplayedBgColor)
        ensureContrastAcross(
            foreground = coverScheme.onSurface,
            backgrounds = surfaces,
            minRatio = maxOf(contrastLevel.minTextContrast, 4.5f),
            preferChroma = false
        )
    }
    val targetUnplayedSecondaryColor = remember(coverScheme, targetUnplayedBgColor, themeBackgroundColor, contrastLevel, isGlasmioActive) {
        val surfaces = if (isGlasmioActive) listOf(targetUnplayedBgColor, themeBackgroundColor) else listOf(targetUnplayedBgColor)
        ensureContrastAcross(
            foreground = coverScheme.onSurfaceVariant,
            backgrounds = surfaces,
            minRatio = maxOf(contrastLevel.minTextContrast * 0.88f, 4.5f),
            preferChroma = false
        )
    }

    val animatedUnplayedColor by animateColorAsState(
        targetValue = targetUnplayedBgColor,
        animationSpec = tween(360),
        label = "MiniPlayerUnplayedColor"
    )
    val animatedPlayedColor by animateColorAsState(
        targetValue = targetPlayedFillColor,
        animationSpec = tween(360),
        label = "MiniPlayerPlayedColor"
    )
    val animatedPlayedPrimaryColor by animateColorAsState(
        targetValue = targetPlayedPrimaryColor,
        animationSpec = tween(360),
        label = "MiniPlayerPlayedPrimaryColor"
    )
    val animatedPlayedSecondaryColor by animateColorAsState(
        targetValue = targetPlayedSecondaryColor,
        animationSpec = tween(360),
        label = "MiniPlayerPlayedSecondaryColor"
    )
    val animatedUnplayedPrimaryColor by animateColorAsState(
        targetValue = targetUnplayedPrimaryColor,
        animationSpec = tween(360),
        label = "MiniPlayerUnplayedPrimaryColor"
    )
    val animatedUnplayedSecondaryColor by animateColorAsState(
        targetValue = targetUnplayedSecondaryColor,
        animationSpec = tween(360),
        label = "MiniPlayerUnplayedSecondaryColor"
    )

    // 仅在 drawBehind 绘制阶段读取 positionMsState.value，避免整个 MainScreen 与 MiniPlayerBar 随播放进度高频重组
    val positionMsState = positionMsFlow.collectAsState()

    // 水平滑动切歌：跟随手指水平偏移，松手超过阈值切歌并回弹
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }
    val swipeThresholdPx = with(density) { 52.dp.toPx() }
    val maxDragPx = with(density) { 140.dp.toPx() }

    val animatedOffsetX by animateFloatAsState(
        targetValue = dragOffsetX,
        animationSpec = if (isDragging) {
            snap()
        } else {
            spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessMedium
            )
        },
        label = "MiniPlayerSwipeOffset"
    )

    val capsuleShape = if (isGlasmioActive) Capsule() else RoundedCornerShape(percent = 50)

    val capsuleBody: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isGlasmioActive) Modifier
                    else Modifier.offset { IntOffset(animatedOffsetX.roundToInt(), 0) }
                )
                .clip(capsuleShape)
                .drawBehind {
                    // 未播放部分色彩：Glasmio 模式下由液态玻璃壳体承载，Material 模式下绘制实体背景色
                    if (!isGlasmioActive) {
                        drawRect(color = animatedUnplayedColor)
                    }
                    // 已播放部分色彩：歌曲封面的 Material 取色结果（整条播放栏作为进度条）
                    val p = if (hasMedia && durationMs > 0L) {
                        (positionMsState.value.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    if (p > 0f) {
                        drawRect(
                            color = if (isGlasmioActive) animatedPlayedColor.copy(alpha = 0.88f) else animatedPlayedColor,
                            size = size.copy(width = size.width * p)
                        )
                    }
                }
                .pointerInput(hasMedia, onSkipNext, onSkipPrevious) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            isDragging = true
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            dragOffsetX = (dragOffsetX + dragAmount).coerceIn(-maxDragPx, maxDragPx)
                        },
                        onDragEnd = {
                            val finalDrag = dragOffsetX
                            isDragging = false
                            dragOffsetX = 0f
                            if (hasMedia) {
                                if (finalDrag <= -swipeThresholdPx) {
                                    onSkipNext()
                                } else if (finalDrag >= swipeThresholdPx) {
                                    onSkipPrevious()
                                }
                            }
                        },
                        onDragCancel = {
                            isDragging = false
                            dragOffsetX = 0f
                        }
                    )
                }
                .clickable(enabled = hasMedia, onClick = onClick)
                .testTag("floating_mini_player_bar")
        ) {
            // 1. 未播放端前景层（承载交互、无障碍语义与 testTag，视觉裁剪至 [splitX, width]）
            MiniPlayerForegroundRow(
                media = media,
                isPlaying = isPlaying,
                hasMedia = hasMedia,
                primaryColor = animatedUnplayedPrimaryColor,
                secondaryColor = animatedUnplayedSecondaryColor,
                onTogglePlayPause = onTogglePlayPause,
                onQueueClick = onQueueClick,
                interactive = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .drawWithContent {
                        val splitX = if (hasMedia && durationMs > 0L) {
                            size.width * (positionMsState.value.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        if (splitX < size.width) {
                            clipRect(left = splitX, right = size.width) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    }
            )

            // 2. 已播放端前景层（像素级对齐的镜像层，视觉裁剪至 [0, splitX]，允许单个字符被进度线分割）
            if (hasMedia) {
                MiniPlayerForegroundRow(
                    media = media,
                    isPlaying = isPlaying,
                    hasMedia = hasMedia,
                    primaryColor = animatedPlayedPrimaryColor,
                    secondaryColor = animatedPlayedSecondaryColor,
                    onTogglePlayPause = {},
                    onQueueClick = {},
                    interactive = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clearAndSetSemantics { }
                        .drawWithContent {
                            val splitX = if (durationMs > 0L) {
                                size.width * (positionMsState.value.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            if (splitX > 0f) {
                                clipRect(left = 0f, right = splitX) {
                                    this@drawWithContent.drawContent()
                                }
                            }
                        }
                )
            }

            // 3. 左侧圆形封面（独立单一层，保持原色不被进度裁剪）
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 8.dp)
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(coverScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                if (media?.coverUrl != null) {
                    AsyncImage(
                        model = media.coverUrl,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Icon(
                        painter = androidx.compose.ui.res.painterResource(id = Akari.NCM.player.R.drawable.ic_ame_status),
                        contentDescription = null,
                        tint = coverScheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }

    // 外圈无任何背景遮罩，仅保留半圆胶囊本体
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        if (isGlasmioActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AmeGlasmioCapsuleContainer(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset { IntOffset(animatedOffsetX.roundToInt(), 0) },
                tintColor = animatedUnplayedColor.copy(alpha = if (isDarkTheme) 0.62f else 0.76f)
            ) {
                capsuleBody()
            }
        } else {
            capsuleBody()
        }
    }
}

@Composable
private fun MiniPlayerForegroundRow(
    media: PlayableMedia?,
    isPlaying: Boolean,
    hasMedia: Boolean,
    primaryColor: Color,
    secondaryColor: Color,
    onTogglePlayPause: () -> Unit,
    onQueueClick: () -> Unit,
    interactive: Boolean,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .padding(start = 8.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 封面占位，保证两侧前景层与独立封面层像素级对齐
        Spacer(modifier = Modifier.size(42.dp))
        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = media?.title ?: "暂未播放音乐",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (hasMedia) primaryColor else secondaryColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = media?.artist ?: "左右滑动切换歌曲",
                style = MaterialTheme.typography.bodySmall,
                color = secondaryColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .then(
                    if (interactive) {
                        Modifier
                            .clickable(
                                enabled = hasMedia,
                                role = Role.Button,
                                onClick = onTogglePlayPause
                            )
                            .testTag("mini_player_play_pause")
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (interactive) {
                    if (isPlaying) "暂停" else "播放"
                } else {
                    null
                },
                tint = primaryColor,
                modifier = Modifier.size(28.dp)
            )
        }

        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .then(
                    if (interactive) {
                        Modifier
                            .clickable(
                                role = Role.Button,
                                onClick = onQueueClick
                            )
                            .testTag("mini_player_queue")
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                contentDescription = if (interactive) "播放队列" else null,
                tint = primaryColor,
                modifier = Modifier.size(25.dp)
            )
        }
    }
}
