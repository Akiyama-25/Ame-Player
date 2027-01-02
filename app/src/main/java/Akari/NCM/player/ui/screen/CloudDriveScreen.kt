package Akari.NCM.player.ui.screen

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.api.NcmCloudDriveApi
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaylistSourceType
import Akari.NCM.player.core.cloud.CloudFormatters
import Akari.NCM.player.core.cloud.CloudQuota
import Akari.NCM.player.core.cloud.CloudSong
import Akari.NCM.player.core.cloud.CloudSongFilter
import Akari.NCM.player.data.AudioDownloadManager
import Akari.NCM.player.data.cloud.CloudUploadManager
import Akari.NCM.player.ui.component.CloudMatchSheet
import Akari.NCM.player.ui.component.CloudUploadQueueSheet
import Akari.NCM.player.ui.theme.EdgeToEdgeDialogWindowEffect
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.ManageSearch
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

@Composable
fun CloudDriveScreen(
    ncmApi: NcmApi,
    uploadManager: CloudUploadManager,
    audioDownloadManager: AudioDownloadManager,
    currentPlayingId: String?,
    onBack: () -> Unit,
    onPlayTracks: (List<PlayableMedia>, Int, PlaylistSourceType) -> Unit,
    onInsertPlayNext: (PlayableMedia) -> Unit,
    onOpenWiki: (PlayableMedia.Online) -> Unit,
    onOpenComments: (PlayableMedia.Online) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var songs by remember { mutableStateOf<List<CloudSong>>(emptyList()) }
    var quota by remember { mutableStateOf(CloudQuota()) }
    var hasMore by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var showSearchBar by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(CloudSongFilter.ALL) }

    var actionSong by remember { mutableStateOf<CloudSong?>(null) }
    var matchTargetSong by remember { mutableStateOf<CloudSong?>(null) }
    var deleteConfirmSong by remember { mutableStateOf<CloudSong?>(null) }
    var showUploadQueue by remember { mutableStateOf(false) }

    val uploadTasks by uploadManager.tasks.collectAsState()
    val activeUploadCount = remember(uploadTasks) { uploadTasks.count { it.isActive } }

    fun loadPage(reset: Boolean) {
        scope.launch {
            val offset = if (reset) 0 else songs.size
            if (reset) {
                isLoading = true
                errorMessage = null
            } else {
                if (isLoadingMore || !hasMore) return@launch
                isLoadingMore = true
            }
            val res = NcmCloudDriveApi.getCloudSongs(ncmApi = ncmApi, offset = offset, limit = 100)
            res.onSuccess { page ->
                songs = if (reset) {
                    page.songs
                } else {
                    val existingIds = songs.map { it.cloudFileId }.toHashSet()
                    songs + page.songs.filter { it.cloudFileId !in existingIds }
                }
                quota = page.quota
                hasMore = page.hasMore && page.songs.isNotEmpty()
                errorMessage = null
            }.onFailure { err ->
                if (reset) {
                    errorMessage = err.message ?: "获取云盘列表失败"
                } else {
                    hasMore = false
                    Toast.makeText(context, err.message ?: "加载更多失败", Toast.LENGTH_SHORT).show()
                }
            }
            isLoading = false
            isLoadingMore = false
        }
    }

    LaunchedEffect(Unit) {
        loadPage(reset = true)
    }

    // Auto-refresh when new cloud uploads finish publishing
    LaunchedEffect(uploadManager) {
        uploadManager.publishedEvents.collect {
            loadPage(reset = true)
        }
    }

    LaunchedEffect(uploadManager) {
        uploadManager.batchFinished.collect { result ->
            val msg = when {
                result.failed == 0 -> "云盘上传完成 (${result.succeeded} 首)"
                result.succeeded == 0 -> "云盘上传失败 (${result.failed} 首)"
                else -> "上传完成 ${result.succeeded} 首，失败 ${result.failed} 首"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    // Allow selecting standard audio formats AND .ncm files (MIME application/octet-stream or */*)
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            val added = uploadManager.enqueueUris(uris)
            if (added > 0) {
                Toast.makeText(context, "已加入云盘上传队列 ($added 首)", Toast.LENGTH_SHORT).show()
                showUploadQueue = true
            }
        }
    }

    val filteredSongs = remember(songs, searchQuery, filter) {
        val q = searchQuery.trim().lowercase()
        songs.filter { s ->
            val filterOk = when (filter) {
                CloudSongFilter.ALL -> true
                CloudSongFilter.MATCHED -> !s.isUnmatched
                CloudSongFilter.UNMATCHED -> s.isUnmatched
            }
            val queryOk = q.isEmpty() ||
                s.title.lowercase().contains(q) ||
                s.artist.lowercase().contains(q) ||
                s.album.lowercase().contains(q) ||
                s.fileName.lowercase().contains(q)
            filterOk && queryOk
        }
    }

    val listState = rememberLazyListState()
    val shouldLoadMore by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            hasMore && !isLoading && !isLoadingMore && info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 6
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) loadPage(reset = false)
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("cloud_drive_screen"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "音乐云盘",
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("cloud_drive_back_btn")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        showSearchBar = !showSearchBar
                        if (!showSearchBar) searchQuery = ""
                    }) {
                        Icon(
                            if (showSearchBar) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = "搜索"
                        )
                    }
                    IconButton(
                        onClick = { showUploadQueue = true },
                        modifier = Modifier.testTag("cloud_upload_queue_btn")
                    ) {
                        BadgedBox(
                            badge = {
                                if (activeUploadCount > 0) {
                                    Badge { Text(activeUploadCount.toString()) }
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.CloudUpload, contentDescription = "上传队列")
                        }
                    }
                    IconButton(
                        onClick = {
                            filePickerLauncher.launch(arrayOf("audio/*", "application/octet-stream", "*/*"))
                        },
                        modifier = Modifier.testTag("cloud_upload_pick_btn")
                    ) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = "上传音频")
                    }
                    IconButton(
                        onClick = { loadPage(reset = true) },
                        enabled = !isLoading
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (showSearchBar) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("筛选云盘歌曲...") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }

            // Compact Quota & Filter Header
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.Cloud,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "${CloudFormatters.formatBytes(quota.usedBytes)} / ${CloudFormatters.formatBytes(quota.maxBytes)}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = "${quota.songCount.coerceAtLeast(songs.size)} 首",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { quota.usageFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                }
            }

            // Filter & Play All bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CloudSongFilter.entries.forEach { option ->
                        FilterChip(
                            selected = filter == option,
                            onClick = { filter = option },
                            label = { Text(option.label, fontSize = 12.sp) },
                            modifier = Modifier.testTag("cloud_filter_${option.name}")
                        )
                    }
                }
                if (filteredSongs.isNotEmpty()) {
                    FilledTonalButton(
                        onClick = {
                            val playable = filteredSongs.map { it.toPlayableMedia() }
                            onPlayTracks(playable, 0, PlaylistSourceType.ONLINE)
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("cloud_play_all_btn")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("播放全部", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            when {
                isLoading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                errorMessage != null && songs.isEmpty() -> {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(errorMessage!!, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(12.dp))
                        FilledTonalButton(onClick = { loadPage(reset = true) }) {
                            Text("重试")
                        }
                    }
                }
                filteredSongs.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (songs.isEmpty()) "云盘暂无歌曲" else "没有符合条件的歌曲",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(filteredSongs, key = { _, s -> s.cloudFileId }) { index, song ->
                            val isPlayingThis = currentPlayingId == song.playSongId.toString()
                            CloudSongListItem(
                                song = song,
                                isPlaying = isPlayingThis,
                                onClick = {
                                    val playable = filteredSongs.map { it.toPlayableMedia() }
                                    onPlayTracks(playable, index, PlaylistSourceType.ONLINE)
                                },
                                onMoreClick = { actionSong = song }
                            )
                        }
                        if (isLoadingMore) {
                            item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Concise, description-free Cloud Song Action Sheet
    actionSong?.let { target ->
        CloudSongActionBottomSheet(
            song = target,
            onDismiss = { actionSong = null },
            onPlayNext = {
                onInsertPlayNext(target.toPlayableMedia())
                Toast.makeText(context, "已设为下一首播放: ${target.title}", Toast.LENGTH_SHORT).show()
            },
            onDownloadOriginal = {
                val enqueued = audioDownloadManager.enqueueCloudOriginalDownload(
                    song = target.toPlayableMedia(),
                    fallbackFileName = target.fileName
                ) { res ->
                    res.onSuccess {
                        Toast.makeText(context, "云盘原文件下载完成: ${target.title}", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "下载失败", Toast.LENGTH_SHORT).show()
                    }
                }
                if (enqueued) {
                    Toast.makeText(context, "开始下载云盘原文件: ${target.title}", Toast.LENGTH_SHORT).show()
                }
            },
            onMatchClick = { matchTargetSong = target },
            onUnmatchClick = if (!target.isUnmatched) ({
                scope.launch {
                    val res = NcmCloudDriveApi.matchCloudSong(ncmApi, target.cloudFileId, 0L)
                    res.onSuccess {
                        Toast.makeText(context, "已取消匹配", Toast.LENGTH_SHORT).show()
                        loadPage(reset = true)
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "取消匹配失败", Toast.LENGTH_SHORT).show()
                    }
                }
            }) else null,
            onWikiClick = if (!target.isUnmatched) ({ onOpenWiki(target.toPlayableMedia()) }) else null,
            onCommentsClick = if (!target.isUnmatched) ({ onOpenComments(target.toPlayableMedia()) }) else null,
            onDeleteClick = { deleteConfirmSong = target }
        )
    }

    matchTargetSong?.let { target ->
        CloudMatchSheet(
            cloudSong = target,
            ncmApi = ncmApi,
            onDismiss = { matchTargetSong = null },
            onMatchUpdated = { loadPage(reset = true) }
        )
    }

    deleteConfirmSong?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteConfirmSong = null },
            title = { Text("删除云盘歌曲") },
            text = { Text("确认从网易云云盘永久删除「${target.title}」吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteConfirmSong = null
                        scope.launch {
                            val res = NcmCloudDriveApi.deleteCloudSongs(ncmApi, listOf(target.cloudFileId))
                            res.onSuccess {
                                songs = songs.filterNot { it.cloudFileId == target.cloudFileId }
                                quota = quota.copy(
                                    usedBytes = (quota.usedBytes - target.fileSizeBytes).coerceAtLeast(0L),
                                    songCount = (quota.songCount - 1).coerceAtLeast(0)
                                )
                                Toast.makeText(context, "已从云盘删除", Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                Toast.makeText(context, err.message ?: "删除失败", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmSong = null }) {
                    Text("取消")
                }
            }
        )
    }

    if (showUploadQueue) {
        CloudUploadQueueSheet(
            uploadManager = uploadManager,
            onDismiss = { showUploadQueue = false }
        )
    }
}

@Composable
private fun CloudSongListItem(
    song: CloudSong,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onMoreClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isPlaying) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                if (!song.coverUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = song.coverUrl,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Icon(
                        Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = song.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (isPlaying) FontWeight.Bold else FontWeight.Medium,
                        color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (song.isUnmatched) {
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer
                        ) {
                            Text(
                                text = "未匹配",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                val metaParts = buildList {
                    if (song.artist.isNotBlank()) add(song.artist)
                    if (song.album.isNotBlank()) add(song.album)
                    if (song.bitrateKbps > 0) add("${song.bitrateKbps}k")
                    if (song.fileSizeBytes > 0L) add(CloudFormatters.formatBytes(song.fileSizeBytes))
                }
                Text(
                    text = metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onMoreClick) {
                Icon(
                    Icons.Rounded.MoreVert,
                    contentDescription = "更多操作",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CloudSongActionBottomSheet(
    song: CloudSong,
    onDismiss: () -> Unit,
    onPlayNext: () -> Unit,
    onDownloadOriginal: () -> Unit,
    onMatchClick: () -> Unit,
    onUnmatchClick: (() -> Unit)?,
    onWikiClick: (() -> Unit)?,
    onCommentsClick: (() -> Unit)?,
    onDeleteClick: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        EdgeToEdgeDialogWindowEffect()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 20.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    if (!song.coverUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = song.coverUrl,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = listOf(song.artist, song.fileName.takeIf { it.isNotBlank() }.orEmpty())
                            .filter { it.isNotBlank() }
                            .joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            )

            CloudActionRow(Icons.AutoMirrored.Rounded.QueueMusic, "下一首播放") {
                onPlayNext(); onDismiss()
            }
            CloudActionRow(Icons.Rounded.Download, "下载原文件") {
                onDownloadOriginal(); onDismiss()
            }
            CloudActionRow(
                Icons.Rounded.ManageSearch,
                if (song.isUnmatched) "匹配曲目信息" else "修改曲目匹配"
            ) {
                onDismiss(); onMatchClick()
            }
            if (onUnmatchClick != null) {
                CloudActionRow(Icons.Rounded.LinkOff, "取消匹配") {
                    onDismiss(); onUnmatchClick()
                }
            }
            if (onWikiClick != null) {
                CloudActionRow(Icons.Rounded.AutoStories, "歌曲百科") {
                    onDismiss(); onWikiClick()
                }
            }
            if (onCommentsClick != null) {
                CloudActionRow(Icons.Rounded.ChatBubbleOutline, "查看评论") {
                    onDismiss(); onCommentsClick()
                }
            }
            CloudActionRow(
                icon = Icons.Rounded.DeleteOutline,
                title = "删除云盘歌曲",
                tint = MaterialTheme.colorScheme.error
            ) {
                onDismiss(); onDeleteClick()
            }
        }
    }
}

@Composable
private fun CloudActionRow(
    icon: ImageVector,
    title: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        leadingContent = {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        },
        headlineContent = {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = tint
            )
        }
    )
}
