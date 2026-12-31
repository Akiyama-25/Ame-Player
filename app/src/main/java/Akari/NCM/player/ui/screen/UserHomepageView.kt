package Akari.NCM.player.ui.screen

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.HomepageBlock
import Akari.NCM.player.core.HomepageDragonBall
import Akari.NCM.player.core.HomepageMode
import Akari.NCM.player.core.InfinitePlayMode
import Akari.NCM.player.core.NcmUserPlaylist
import Akari.NCM.player.core.OnlinePlaylistTarget
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaylistLoadType
import Akari.NCM.player.data.UserSessionManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

object HomepageCache {
    var dragonBalls: List<HomepageDragonBall>? = null
    var blocks: List<HomepageBlock>? = null
    var firstSongCover: String? = null
    var recommendBgUrls: List<String>? = null
    var recommendPlaylistIds: List<Long>? = null
    var lastLoginState: Boolean = false

    fun clear() {
        dragonBalls = null
        blocks = null
        firstSongCover = null
        recommendBgUrls = null
        recommendPlaylistIds = null
        lastLoginState = false
    }
}

@Composable
fun UserHomepageView(
    ncmApi: NcmApi,
    sessionManager: UserSessionManager,
    refreshTrigger: Int = 0,
    onPlaylistClick: (OnlinePlaylistTarget) -> Unit,
    onDailyRecommendClick: () -> Unit,
    onInfinitePlayClick: ((InfinitePlayMode, List<PlayableMedia>, String) -> Unit)? = null,
    applyNavBarBottomInset: Boolean = false
) {
    val mode by sessionManager.homepageModeState.collectAsState()
    
    AnimatedContent(
        targetState = mode,
        transitionSpec = {
            fadeIn(animationSpec = tween(300)) togetherWith fadeOut(animationSpec = tween(300))
        },
        label = "HomepageModeTransition"
    ) { currentMode ->
        when (currentMode) {
            HomepageMode.APP_LIKE -> DiscoverBlocksHomepage(
                ncmApi = ncmApi,
                sessionManager = sessionManager,
                refreshTrigger = refreshTrigger,
                onPlaylistClick = onPlaylistClick,
                onDailyRecommendClick = onDailyRecommendClick,
                onInfinitePlayClick = onInfinitePlayClick,
                applyNavBarBottomInset = applyNavBarBottomInset
            )
            HomepageMode.DAILY_ONLY -> DailyOnlyHomepage(
                ncmApi = ncmApi,
                sessionManager = sessionManager,
                refreshTrigger = refreshTrigger,
                onPlaylistClick = onPlaylistClick,
                applyNavBarBottomInset = applyNavBarBottomInset
            )
            HomepageMode.HIGH_QUALITY_ONLY -> HighQualityOnlyHomepage(
                ncmApi = ncmApi,
                refreshTrigger = refreshTrigger,
                onPlaylistClick = onPlaylistClick,
                applyNavBarBottomInset = applyNavBarBottomInset
            )
        }
    }
}

@Composable
internal fun DiscoverBlocksHomepage(
    ncmApi: NcmApi,
    sessionManager: UserSessionManager,
    refreshTrigger: Int = 0,
    onPlaylistClick: (OnlinePlaylistTarget) -> Unit,
    onDailyRecommendClick: () -> Unit,
    onInfinitePlayClick: ((InfinitePlayMode, List<PlayableMedia>, String) -> Unit)? = null,
    applyNavBarBottomInset: Boolean = false
) {
    val cookieState by sessionManager.cookieState.collectAsState()
    val isLoggedIn = remember(cookieState) { sessionManager.isLoggedIn() }
    
    if (HomepageCache.lastLoginState != isLoggedIn) {
        HomepageCache.clear()
    }
    HomepageCache.lastLoginState = isLoggedIn

    var dragonBalls by remember { mutableStateOf(HomepageCache.dragonBalls ?: emptyList<HomepageDragonBall>()) }
    var blocks by remember { mutableStateOf(HomepageCache.blocks ?: emptyList<HomepageBlock>()) }
    var isLoading by remember { mutableStateOf(HomepageCache.dragonBalls == null) }
    
    var recommendBgUrls by remember { mutableStateOf(HomepageCache.recommendBgUrls ?: emptyList<String>()) }
    var recommendPlaylistIds by remember { mutableStateOf(HomepageCache.recommendPlaylistIds ?: emptyList<Long>()) }
    var firstSongCover by remember { mutableStateOf(HomepageCache.firstSongCover) }

    var lastProcessedTrigger by remember { mutableIntStateOf(refreshTrigger) }
    if (refreshTrigger != lastProcessedTrigger) {
        lastProcessedTrigger = refreshTrigger
        HomepageCache.clear()
        dragonBalls = emptyList()
        blocks = emptyList()
        isLoading = true
    }

    LaunchedEffect(isLoggedIn, refreshTrigger) {
        if (HomepageCache.dragonBalls != null) return@LaunchedEffect
        isLoading = true

        var balls = ncmApi.getHomepageDragonBalls()
        if (balls.isEmpty()) {
            balls = listOf(
                HomepageDragonBall(id = -1L, name = "每日推荐"),
                HomepageDragonBall(id = -2L, name = "私人FM")
            )
        }
        // 过滤掉直播和电台
        balls = balls.filter { !it.name.contains("直播") && !it.name.contains("电台") }
        dragonBalls = balls
        HomepageCache.dragonBalls = balls

        if (isLoggedIn) {
            try {
                val songs = ncmApi.getDailyRecommendSongs()
                if (songs.isNotEmpty()) {
                    firstSongCover = songs.first().coverUrl
                    HomepageCache.firstSongCover = firstSongCover
                }
                val playlists = ncmApi.getDailyRecommendPlaylists()
                if (playlists.isNotEmpty()) {
                    recommendBgUrls = playlists.take(3).map { it.coverImgUrl }
                    HomepageCache.recommendBgUrls = recommendBgUrls
                    recommendPlaylistIds = playlists.map { it.id }
                    HomepageCache.recommendPlaylistIds = recommendPlaylistIds
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }

        blocks = ncmApi.getHomepageBlocks()
        HomepageCache.blocks = blocks
        isLoading = false
    }

    Crossfade(
        targetState = isLoading,
        animationSpec = tween(300),
        label = "DiscoverHomepageLoadingTransition"
    ) { loading ->
    if (loading) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            LoadingIndicator()
        }
    } else {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isExpanded = maxWidth >= 840.dp
            val isMedium = maxWidth in 600.dp..839.dp

            val horizontalPadding = when {
                isExpanded -> 32.dp
                isMedium -> 24.dp
                else -> 16.dp
            }
            val itemSpacing = when {
                isExpanded -> 16.dp
                isMedium -> 14.dp
                else -> 12.dp
            }
            val dragonBallWidth = when {
                isExpanded -> 180.dp
                isMedium -> 150.dp
                else -> 120.dp
            }
            val dragonBallHeight = when {
                isExpanded -> 195.dp
                isMedium -> 175.dp
                else -> 160.dp
            }
            val dragonBallCornerRadius = when {
                isExpanded -> 16.dp
                isMedium -> 14.dp
                else -> 12.dp
            }
            val dragonBallTitleSize = when {
                isExpanded -> 16.sp
                isMedium -> 15.sp
                else -> 14.sp
            }
            val dragonBallSubtitleSize = when {
                isExpanded -> 12.sp
                isMedium -> 11.sp
                else -> 10.sp
            }
            val dragonBallPlayIconSize = when {
                isExpanded -> 32.dp
                isMedium -> 28.dp
                else -> 24.dp
            }
            val creativeCardWidth = when {
                isExpanded -> 160.dp
                isMedium -> 135.dp
                else -> 110.dp
            }
            val creativeCornerRadius = when {
                isExpanded -> 12.dp
                isMedium -> 10.dp
                else -> 8.dp
            }
            val creativeTitleSize = when {
                isExpanded -> 14.sp
                isMedium -> 13.sp
                else -> 12.sp
            }
            val creativeLineHeight = when {
                isExpanded -> 18.sp
                isMedium -> 17.sp
                else -> 16.sp
            }
            val sectionTitleStyle = when {
                isExpanded -> MaterialTheme.typography.titleLarge
                isMedium -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.titleMedium
            }
            val sectionVerticalPadding = when {
                isExpanded -> 16.dp
                isMedium -> 14.dp
                else -> 12.dp
            }
            val density = LocalDensity.current
            val textMeasurer = rememberTextMeasurer()
            val baseTextStyle = LocalTextStyle.current
            val creativeCardWidthPx = with(density) { creativeCardWidth.roundToPx().coerceAtLeast(1) }
            val creativeTitleStyle = remember(baseTextStyle, creativeTitleSize, creativeLineHeight) {
                baseTextStyle.copy(fontSize = creativeTitleSize, lineHeight = creativeLineHeight)
            }

            val navBarBottom = if (applyNavBarBottomInset) {
                WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            } else {
                0.dp
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = navBarBottom + 96.dp)
            ) {
                // Dragon Balls
                if (dragonBalls.isNotEmpty()) {
                    item {
                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = sectionVerticalPadding),
                            contentPadding = PaddingValues(horizontal = horizontalPadding),
                            horizontalArrangement = Arrangement.spacedBy(itemSpacing)
                        ) {
                            items(
                                items = dragonBalls,
                                key = { it.id }
                            ) { ball ->
                                val bgUrl = when {
                                    ball.name.contains("推荐") -> firstSongCover
                                    ball.name.contains("FM", ignoreCase = true) || ball.name.contains("心动") -> null
                                    ball.name.contains("歌单") -> recommendBgUrls.getOrNull(1)
                                    ball.name.contains("排行") -> recommendBgUrls.getOrNull(2)
                                    else -> null
                                }
                                DragonBallCard(
                                      modifier = Modifier.animateItem(),
                                      ball = ball,
                                    bgUrl = bgUrl,
                                    cardWidth = dragonBallWidth,
                                    cardHeight = dragonBallHeight,
                                    cornerRadius = dragonBallCornerRadius,
                                    titleSize = dragonBallTitleSize,
                                    subtitleSize = dragonBallSubtitleSize,
                                    playIconSize = dragonBallPlayIconSize,
                                    onClick = {
                                        if (ball.name.contains("推荐")) {
                                            onDailyRecommendClick()
                                        } else {
                                            when (ball.resolveLoadType()) {
                                                PlaylistLoadType.PERSONAL_FM -> {
                                                    if (onInfinitePlayClick != null) {
                                                        onInfinitePlayClick(
                                                            InfinitePlayMode.PersonalFm,
                                                            emptyList(),
                                                            "已开启私人 FM · 无限推荐"
                                                        )
                                                    } else {
                                                        val realId = ball.url.substringAfterLast("id=").toLongOrNull()
                                                            ?: recommendPlaylistIds.getOrNull(0)
                                                            ?: ball.id.takeIf { it > 0 }
                                                        if (realId != null) {
                                                            onPlaylistClick(
                                                                OnlinePlaylistTarget(
                                                                    id = realId,
                                                                    title = ball.name,
                                                                    coverImgUrl = bgUrl ?: ""
                                                                )
                                                            )
                                                        }
                                                    }
                                                }
                                                PlaylistLoadType.HEARTBEAT_INTELLIGENCE -> {
                                                    val realId = ball.url.substringAfterLast("id=").toLongOrNull()
                                                        ?: recommendPlaylistIds.getOrNull(0)
                                                        ?: ball.id.takeIf { it > 0 }
                                                        ?: 0L
                                                    if (onInfinitePlayClick != null) {
                                                        onInfinitePlayClick(
                                                            InfinitePlayMode.Heartbeat(playlistId = realId),
                                                            emptyList(),
                                                            "已开启心动模式 · 智能推荐"
                                                        )
                                                    } else if (realId > 0L) {
                                                        onPlaylistClick(
                                                            OnlinePlaylistTarget(
                                                                id = realId,
                                                                title = ball.name,
                                                                coverImgUrl = bgUrl ?: ""
                                                            )
                                                        )
                                                    }
                                                }
                                                else -> {
                                                    val realId = ball.url.substringAfterLast("id=").toLongOrNull()
                                                        ?: ball.id.takeIf { it > 0 }
                                                    if (realId != null) {
                                                        onPlaylistClick(
                                                            OnlinePlaylistTarget(
                                                                id = realId,
                                                                title = ball.name,
                                                                coverImgUrl = bgUrl ?: ""
                                                            )
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                // Blocks (Playlists)
                items(
                    items = blocks,
                    key = { it.blockCode.ifBlank { it.title } }
                ) { block ->
                    val blockMaxTitleLines = remember(
                        block.creatives,
                        creativeCardWidthPx,
                        creativeTitleStyle,
                        textMeasurer
                    ) {
                        block.creatives.maxOfOrNull { creative ->
                            if (creative.title.isEmpty()) 1
                            else textMeasurer.measure(
                                text = creative.title,
                                style = creativeTitleStyle,
                                constraints = Constraints(maxWidth = creativeCardWidthPx)
                            ).lineCount
                        }?.coerceAtLeast(1) ?: 1
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = sectionVerticalPadding)
                    ) {
                        Text(
                            text = block.title.ifBlank { "推荐歌单" },
                            style = sectionTitleStyle,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = horizontalPadding, vertical = 8.dp)
                        )
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = horizontalPadding),
                            horizontalArrangement = Arrangement.spacedBy(itemSpacing)
                        ) {
                            items(
                                items = block.creatives,
                                key = { it.resourceId.ifBlank { it.title } }
                            ) { creative ->
                                BlockCreativeCard(
                                    modifier = Modifier.animateItem(),
                                    creative = creative,
                                    cardWidth = creativeCardWidth,
                                    cornerRadius = creativeCornerRadius,
                                    titleSize = creativeTitleSize,
                                    lineHeight = creativeLineHeight,
                                    minTitleLines = blockMaxTitleLines,
                                    onClick = {
                                        when (creative.resolveLoadType()) {
                                            PlaylistLoadType.SONG_RADIO -> {
                                                val seedId = creative.seedSongId?.takeIf { it.isNotBlank() } ?: creative.resourceId
                                                if (onInfinitePlayClick != null && seedId.isNotBlank()) {
                                                    onInfinitePlayClick(
                                                        InfinitePlayMode.SongRadio(
                                                            seedSongId = seedId,
                                                            seedSongTitle = creative.title
                                                        ),
                                                        listOfNotNull(creative.seedSong),
                                                        "正在从《${creative.title}》开启单曲漫游"
                                                    )
                                                } else {
                                                    val id = creative.resourceId.toLongOrNull()
                                                    if (id != null) {
                                                        onPlaylistClick(
                                                            OnlinePlaylistTarget(
                                                                id = id,
                                                                title = creative.title,
                                                                coverImgUrl = creative.imageUrl,
                                                                playCount = creative.playCount
                                                            )
                                                        )
                                                    }
                                                }
                                            }
                                            PlaylistLoadType.SEED_RADAR_RADIO -> {
                                                val seedId = creative.seedSongId ?: ""
                                                val fallbackPlaylistId = creative.resourceId.toLongOrNull()
                                                if (onInfinitePlayClick != null && seedId.isNotBlank()) {
                                                    onInfinitePlayClick(
                                                        InfinitePlayMode.SongRadio(
                                                            seedSongId = seedId,
                                                            seedSongTitle = creative.title,
                                                            fallbackPlaylistId = fallbackPlaylistId
                                                        ),
                                                        listOfNotNull(creative.seedSong),
                                                        "正在开启雷达漫游：${creative.title}"
                                                    )
                                                } else if (fallbackPlaylistId != null) {
                                                    onPlaylistClick(
                                                        OnlinePlaylistTarget(
                                                            id = fallbackPlaylistId,
                                                            title = creative.title,
                                                            coverImgUrl = creative.imageUrl,
                                                            playCount = creative.playCount
                                                        )
                                                    )
                                                }
                                            }
                                            else -> {
                                                val id = creative.resourceId.toLongOrNull()
                                                if (id != null) {
                                                    onPlaylistClick(
                                                        OnlinePlaylistTarget(
                                                            id = id,
                                                            title = creative.title,
                                                            coverImgUrl = creative.imageUrl,
                                                            playCount = creative.playCount
                                                        )
                                                    )
                                                }
                                            }
                                        }
                                    }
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

@Composable
internal fun DailyOnlyHomepage(
    ncmApi: NcmApi,
    sessionManager: UserSessionManager,
    refreshTrigger: Int = 0,
    onPlaylistClick: (OnlinePlaylistTarget) -> Unit,
    applyNavBarBottomInset: Boolean = false
) {
    var playlists by remember { mutableStateOf(emptyList<NcmUserPlaylist>()) }
    var isLoading by remember { mutableStateOf(true) }
    val cookieState by sessionManager.cookieState.collectAsState()
    val isLoggedIn = remember(cookieState) { sessionManager.isLoggedIn() }

    if (!isLoggedIn) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("每日推荐需要登录网易云音乐账号才能查看", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    LaunchedEffect(refreshTrigger) {
        isLoading = true
        playlists = ncmApi.getDailyRecommendPlaylists()
        isLoading = false
    }

    Crossfade(
        targetState = isLoading,
        animationSpec = tween(300),
        label = "DailyHomepageLoadingTransition"
    ) { loading ->
        if (loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
        } else {
            PlaylistGrid(
                playlists = playlists,
                onPlaylistClick = onPlaylistClick,
                applyNavBarBottomInset = applyNavBarBottomInset
            )
        }
    }
}

@Composable
internal fun HighQualityOnlyHomepage(
    ncmApi: NcmApi,
    refreshTrigger: Int = 0,
    onPlaylistClick: (OnlinePlaylistTarget) -> Unit,
    applyNavBarBottomInset: Boolean = false
) {
    var playlists by remember { mutableStateOf(emptyList<NcmUserPlaylist>()) }
    var isLoading by remember { mutableStateOf(true) }

    LaunchedEffect(refreshTrigger) {
        isLoading = true
        playlists = ncmApi.getHighQualityPlaylists()
        isLoading = false
    }

    Crossfade(
        targetState = isLoading,
        animationSpec = tween(300),
        label = "HighQualityHomepageLoadingTransition"
    ) { loading ->
        if (loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
        } else {
            PlaylistGrid(
                playlists = playlists,
                onPlaylistClick = onPlaylistClick,
                applyNavBarBottomInset = applyNavBarBottomInset
            )
        }
    }
}

@Composable
internal fun PlaylistGrid(
    playlists: List<NcmUserPlaylist>,
    onPlaylistClick: (OnlinePlaylistTarget) -> Unit,
    modifier: Modifier = Modifier,
    applyNavBarBottomInset: Boolean = false
) {
    val navBarBottom = if (applyNavBarBottomInset) {
        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    } else {
        0.dp
    }
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val width = maxWidth
        val isExpanded = width >= 840.dp
        val isMedium = width in 600.dp..839.dp

        val horizontalPadding = when {
            isExpanded -> 28.dp
            isMedium -> 20.dp
            else -> 16.dp
        }
        val topPadding = when {
            isExpanded -> 20.dp
            isMedium -> 16.dp
            else -> 12.dp
        }
        val bottomPadding = navBarBottom + 96.dp
        val horizontalSpacing = when {
            isExpanded -> 16.dp
            isMedium -> 14.dp
            else -> 12.dp
        }
        val verticalSpacing = when {
            isExpanded -> 20.dp
            isMedium -> 16.dp
            else -> 14.dp
        }
        val minItemSize = when {
            isExpanded -> 140.dp
            isMedium -> 130.dp
            else -> 110.dp
        }
        val titleFontSize = when {
            isExpanded -> 13.sp
            isMedium -> 12.5.sp
            else -> 12.sp
        }
        val titleLineHeight = when {
            isExpanded -> 18.sp
            isMedium -> 17.sp
            else -> 16.sp
        }
        val spacerHeight = when {
            isExpanded -> 8.dp
            else -> 6.dp
        }

        if (playlists.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "暂无歌单内容",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = minItemSize),
                contentPadding = PaddingValues(
                    start = horizontalPadding,
                    end = horizontalPadding,
                    top = topPadding,
                    bottom = bottomPadding
                ),
                horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
                verticalArrangement = Arrangement.spacedBy(verticalSpacing),
                modifier = Modifier.fillMaxSize()
            ) {
                items(
                    items = playlists,
                    key = { it.id }
                ) { playlist ->
                    PlaylistGridItem(
                          modifier = Modifier.animateItem(),
                          playlist = playlist,
                        titleFontSize = titleFontSize,
                        titleLineHeight = titleLineHeight,
                        spacerHeight = spacerHeight,
                        onClick = {
                            onPlaylistClick(
                                OnlinePlaylistTarget(
                                    id = playlist.id,
                                    title = playlist.name,
                                    coverImgUrl = playlist.coverImgUrl,
                                    trackCount = playlist.trackCount,
                                    playCount = playlist.playCount,
                                    creatorName = playlist.creatorName,
                                    description = playlist.description
                                )
                            )
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun PlaylistGridItem(
    playlist: NcmUserPlaylist,
    titleFontSize: TextUnit,
    titleLineHeight: TextUnit,
    spacerHeight: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            if (playlist.coverImgUrl.isNotBlank()) {
                AsyncImage(
                    model = playlist.coverImgUrl,
                    contentDescription = playlist.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Icon(
                    painter = androidx.compose.ui.res.painterResource(id = Akari.NCM.player.R.drawable.ic_ame_status),
                    contentDescription = null,
                    modifier = Modifier
                        .size(36.dp)
                        .align(Alignment.Center),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                )
            }
        }
        Spacer(modifier = Modifier.height(spacerHeight))
        Text(
            text = playlist.name,
            fontSize = titleFontSize,
            lineHeight = titleLineHeight,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
internal fun DragonBallCard(
    ball: HomepageDragonBall,
    modifier: Modifier = Modifier,
    bgUrl: String?,
    cardWidth: Dp = 120.dp,
    cardHeight: Dp = 160.dp,
    cornerRadius: Dp = 12.dp,
    titleSize: TextUnit = 14.sp,
    subtitleSize: TextUnit = 10.sp,
    playIconSize: Dp = 24.dp,
    onClick: () -> Unit
) {
    val loadType = remember(ball) { ball.resolveLoadType() }
    val isHeartbeatCard = ball.name.contains("FM", ignoreCase = true) ||
        ball.name.contains("心动") ||
        loadType == PlaylistLoadType.PERSONAL_FM ||
        loadType == PlaylistLoadType.HEARTBEAT_INTELLIGENCE

    val title = when {
        ball.name.contains("推荐") -> "每日推荐"
        isHeartbeatCard -> "心动模式"
        else -> ball.name
    }
    val subtitle = when {
        ball.name.contains("推荐") -> "今日限定好歌推荐"
        isHeartbeatCard -> "红心歌曲和相似推荐"
        else -> ""
    }
    val gradientColors = remember(ball.id) {
        when {
            ball.name.contains("推荐") -> listOf(
                androidx.compose.ui.graphics.Color(0xFF8E9EAB),
                androidx.compose.ui.graphics.Color(0xFFEEF2F3)
            )
            else -> listOf(
                androidx.compose.ui.graphics.Color(0xFF9D50BB),
                androidx.compose.ui.graphics.Color(0xFF6E48AA)
            )
        }
    }

    val heartbeatSurfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val heartbeatInvertedColor = MaterialTheme.colorScheme.onSurface
    val titleColor = if (isHeartbeatCard) heartbeatInvertedColor else androidx.compose.ui.graphics.Color.White
    val subtitleColor = if (isHeartbeatCard) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        androidx.compose.ui.graphics.Color.White.copy(alpha = 0.8f)
    }
    val playIconTint = if (isHeartbeatCard) heartbeatInvertedColor else androidx.compose.ui.graphics.Color.White
    val heartIconSize = (cardWidth * 0.42f).coerceIn(44.dp, 68.dp)
    val contentPadding = (cornerRadius.value * 0.85f).dp.coerceAtLeast(10.dp)

    val backgroundModifier = if (isHeartbeatCard) {
        Modifier.background(heartbeatSurfaceColor)
    } else {
        Modifier.background(
            brush = androidx.compose.ui.graphics.Brush.verticalGradient(gradientColors)
        )
    }

    Box(
        modifier = modifier
            .width(cardWidth)
            .height(cardHeight)
            .clip(RoundedCornerShape(cornerRadius))
            .then(backgroundModifier)
            .clickable(onClick = onClick)
    ) {
        if (!isHeartbeatCard) {
            if (bgUrl != null) {
                AsyncImage(
                    model = bgUrl,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("dragon_ball_cover_${ball.id}"),
                    contentScale = ContentScale.Crop,
                    alpha = 0.5f
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        brush = androidx.compose.ui.graphics.Brush.verticalGradient(
                            colors = listOf(
                                androidx.compose.ui.graphics.Color.Transparent,
                                androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.6f)
                            )
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                if (isHeartbeatCard) {
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = null,
                        tint = heartbeatInvertedColor,
                        modifier = Modifier
                            .size(heartIconSize)
                            .testTag("heartbeat_heart_icon")
                    )
                }
            }

            if (subtitle.isNotEmpty()) {
                Text(
                    text = title,
                    color = titleColor,
                    fontSize = titleSize,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = subtitle,
                        color = subtitleColor,
                        fontSize = subtitleSize,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dragon_ball_subtitle_${ball.id}")
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = playIconTint,
                        modifier = Modifier
                            .size(playIconSize)
                            .testTag("dragon_ball_play_icon_${ball.id}")
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        color = titleColor,
                        fontSize = titleSize,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = playIconTint,
                        modifier = Modifier
                            .size(playIconSize)
                            .testTag("dragon_ball_play_icon_${ball.id}")
                    )
                }
            }
        }
    }
}

@Composable
internal fun BlockCreativeCard(
    creative: HomepageBlock.Creative,
    modifier: Modifier = Modifier,
    cardWidth: Dp = 110.dp,
    cornerRadius: Dp = 8.dp,
    titleSize: TextUnit = 12.sp,
    lineHeight: TextUnit = 16.sp,
    minTitleLines: Int = 1,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .width(cardWidth)
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .size(cardWidth)
                .clip(RoundedCornerShape(cornerRadius))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            AsyncImage(
                model = creative.imageUrl,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = creative.title,
            fontSize = titleSize,
            minLines = minTitleLines,
            lineHeight = lineHeight
        )
    }
}
