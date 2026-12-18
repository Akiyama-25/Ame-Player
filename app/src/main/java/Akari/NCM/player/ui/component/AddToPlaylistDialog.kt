package Akari.NCM.player.ui.component

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.data.CustomPlaylist
import Akari.NCM.player.data.PlaylistCategory
import Akari.NCM.player.data.PlaylistManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistDialog(
    song: PlayableMedia,
    playlistManager: PlaylistManager,
    ncmApi: NcmApi? = null,
    excludedPlaylistId: String? = null,
    excludedNcmPlaylistId: Long? = null,
    onDismiss: () -> Unit,
    onAdded: (String) -> Unit
) {
    AddSongsToPlaylistDialog(
        songs = listOf(song),
        playlistManager = playlistManager,
        ncmApi = ncmApi,
        excludedPlaylistId = excludedPlaylistId,
        excludedNcmPlaylistId = excludedNcmPlaylistId,
        onDismiss = onDismiss,
        onAdded = { playlistName, _ -> onAdded(playlistName) }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSongsToPlaylistDialog(
    songs: List<PlayableMedia>,
    playlistManager: PlaylistManager,
    ncmApi: NcmApi? = null,
    excludedPlaylistId: String? = null,
    excludedNcmPlaylistId: Long? = null,
    onDismiss: () -> Unit,
    onAdded: (playlistName: String, addedCount: Int) -> Unit
) {
    val scope = rememberCoroutineScope()
    val allPlaylists by playlistManager.playlists.collectAsState()
    val targetPlaylists = remember(allPlaylists, excludedPlaylistId, excludedNcmPlaylistId) {
        allPlaylists.filter { playlist ->
            val excludedByLocalId = excludedPlaylistId != null && playlist.id == excludedPlaylistId
            val excludedByNcmId = excludedNcmPlaylistId != null && excludedNcmPlaylistId > 0L && playlist.ncmPlaylistId == excludedNcmPlaylistId
            val isSystemVirtualPlaylist = playlist.isSystemLocalPlaylist
            val isReadOnlyCloud = playlist.isCloudAlbum || playlist.resolvedCategory == PlaylistCategory.SUBSCRIBED_PLAYLIST
            !excludedByLocalId && !excludedByNcmId && !isSystemVirtualPlaylist && !isReadOnlyCloud
        }
    }
    val unmatchedLocalSongs = remember(songs, allPlaylists) {
        playlistManager.findUnmatchedLocalSongs(songs)
    }
    val canAddToCloud = unmatchedLocalSongs.isEmpty() && songs.isNotEmpty()
    var showCreateDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var createAsCloud by remember(ncmApi) { mutableStateOf(false) }
    var createAsPrivateCloud by remember { mutableStateOf(false) }
    var isCreatingCloud by remember { mutableStateOf(false) }
    var createErrorText by remember { mutableStateOf<String?>(null) }
    var rejectedCloudTargetName by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (songs.size > 1) "批量添加到歌单" else "添加到歌单",
                fontWeight = FontWeight.ExtraBold
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (songs.size == 1) songs.first().title else "已选择 ${songs.size} 首歌曲",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                if (!canAddToCloud) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cloud_playlist_disabled_notice")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.CloudOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "包含 ${unmatchedLocalSongs.size} 首未匹配云端 ID 的本地歌曲，不可移入云端歌单",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Surface(
                    onClick = {
                        createErrorText = null
                        createAsCloud = ncmApi != null && canAddToCloud
                        createAsPrivateCloud = false
                        showCreateDialog = true
                    },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.Add,
                            contentDescription = "新建歌单",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            "新建歌单",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (targetPlaylists.isEmpty()) {
                    Text(
                        "暂无可添加的目标歌单",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                    ) {
                        items(targetPlaylists, key = { it.id }) { playlist ->
                            val isCloudRestricted = playlist.isCloudPlaylist && !canAddToCloud
                            PlaylistItem(
                                playlist = playlist,
                                warningNote = if (isCloudRestricted) "包含未匹配本地歌曲，不可移入" else null,
                                onClick = {
                                    if (isCloudRestricted) {
                                        rejectedCloudTargetName = playlist.name
                                        return@PlaylistItem
                                    }
                                    val addedCount = playlistManager.addSongsToPlaylist(playlist.id, songs)
                                    val cloudPlaylistId = playlist.ncmPlaylistId
                                    if (cloudPlaylistId != null && cloudPlaylistId > 0L && ncmApi != null && canAddToCloud) {
                                        val cloudIds = songs.mapNotNull { playlistManager.resolveCloudSongId(it)?.toString() }.distinct()
                                        if (cloudIds.isNotEmpty()) {
                                            scope.launch(Dispatchers.IO) {
                                                ncmApi.updatePlaylistTracks("add", cloudPlaylistId, cloudIds.joinToString(","))
                                            }
                                        }
                                    }
                                    onAdded(playlist.name, addedCount)
                                    onDismiss()
                                }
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
                        text = "取消",
                        onClick = onDismiss,
                        style = ExpressiveButtonStyle.TONAL
                    )
                )
            )
        }
    )

    if (rejectedCloudTargetName != null) {
        val previewNames = unmatchedLocalSongs.take(3).joinToString("、") { "「${it.title}」" }
        val suffix = if (unmatchedLocalSongs.size > 3) " 等 ${unmatchedLocalSongs.size} 首歌曲" else ""
        val rejectMessage = if (songs.size == 1) {
            "$previewNames 为本地未匹配云端 ID 的歌曲，不可移入云端歌单「$rejectedCloudTargetName」，已拒绝本次移入。"
        } else {
            "多选歌曲中包含本地未匹配云端 ID 的歌曲（$previewNames$suffix），不可移入云端歌单「$rejectedCloudTargetName」，已拒绝本次移入。"
        }
        AlertDialog(
            onDismissRequest = { rejectedCloudTargetName = null },
            modifier = Modifier.testTag("cloud_playlist_reject_dialog"),
            icon = {
                Icon(
                    Icons.Rounded.CloudOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = { Text("无法移入云端歌单", fontWeight = FontWeight.ExtraBold) },
            text = { Text(rejectMessage) },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = "知道了",
                            onClick = { rejectedCloudTargetName = null },
                            style = ExpressiveButtonStyle.FILLED
                        )
                    )
                )
            }
        )
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { if (!isCreatingCloud) showCreateDialog = false },
            title = { Text("创建歌单", fontWeight = FontWeight.ExtraBold) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = newPlaylistName,
                        onValueChange = {
                            newPlaylistName = it
                            createErrorText = null
                        },
                        label = { Text("歌单名称") },
                        singleLine = true,
                        enabled = !isCreatingCloud,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (ncmApi != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = !createAsCloud,
                                onClick = {
                                    if (!isCreatingCloud) {
                                        createAsCloud = false
                                        createErrorText = null
                                    }
                                },
                                label = { Text("Ame 本地歌单") },
                                modifier = Modifier.testTag("chip_create_local_playlist")
                            )
                            FilterChip(
                                selected = createAsCloud,
                                onClick = {
                                    if (!isCreatingCloud) {
                                        createAsCloud = true
                                        createErrorText = null
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.Cloud,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = { Text("云端歌单") },
                                modifier = Modifier.testTag("chip_create_cloud_playlist")
                            )
                        }
                        if (createAsCloud) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isCreatingCloud) {
                                        createAsPrivateCloud = !createAsPrivateCloud
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = createAsPrivateCloud,
                                    onCheckedChange = { if (!isCreatingCloud) createAsPrivateCloud = it }
                                )
                                Text("设为隐私歌单", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }

                    if (!createErrorText.isNullOrBlank()) {
                        Text(
                            text = createErrorText!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = if (isCreatingCloud) "创建中..." else "创建并添加",
                            enabled = !isCreatingCloud && newPlaylistName.isNotBlank(),
                            onClick = {
                                val trimmed = newPlaylistName.trim()
                                if (trimmed.isEmpty()) return@AdaptiveButtonSpec
                                if (createAsCloud && ncmApi != null) {
                                    if (!canAddToCloud) {
                                        showCreateDialog = false
                                        rejectedCloudTargetName = trimmed
                                        return@AdaptiveButtonSpec
                                    }
                                    isCreatingCloud = true
                                    createErrorText = null
                                    scope.launch {
                                        val createdCloud = withContext(Dispatchers.IO) {
                                            ncmApi.createCloudPlaylist(trimmed, privacy = createAsPrivateCloud)
                                        }
                                        if (createdCloud == null) {
                                            isCreatingCloud = false
                                            createErrorText = "云端歌单创建失败，请检查登录状态或网络连接"
                                            return@launch
                                        }
                                        val localRecord = playlistManager.createCloudPlaylistRecord(createdCloud)
                                        val addedCount = playlistManager.addSongsToPlaylist(localRecord.id, songs)
                                        val cloudIds = songs.mapNotNull { playlistManager.resolveCloudSongId(it)?.toString() }.distinct()
                                        if (cloudIds.isNotEmpty()) {
                                            withContext(Dispatchers.IO) {
                                                ncmApi.updatePlaylistTracks("add", createdCloud.id, cloudIds.joinToString(","))
                                            }
                                        }
                                        isCreatingCloud = false
                                        newPlaylistName = ""
                                        showCreateDialog = false
                                        onAdded(localRecord.name, addedCount)
                                        onDismiss()
                                    }
                                } else {
                                    val created = playlistManager.createPlaylist(trimmed)
                                    val addedCount = playlistManager.addSongsToPlaylist(created.id, songs)
                                    newPlaylistName = ""
                                    showCreateDialog = false
                                    onAdded(created.name, addedCount)
                                    onDismiss()
                                }
                            },
                            style = ExpressiveButtonStyle.FILLED
                        ),
                        AdaptiveButtonSpec(
                            text = "取消",
                            enabled = !isCreatingCloud,
                            onClick = { showCreateDialog = false },
                            style = ExpressiveButtonStyle.TONAL
                        )
                    )
                )
            }
        )
    }
}

@Composable
private fun PlaylistItem(
    playlist: CustomPlaylist,
    warningNote: String? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .testTag("add_to_playlist_item_${playlist.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Rounded.QueueMusic,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    playlist.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (playlist.isCloudPlaylist) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ) {
                        Text(
                            text = "云端",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
            }
            Text(
                text = warningNote ?: "${playlist.songs.size} 首歌曲",
                style = MaterialTheme.typography.bodySmall,
                color = if (warningNote != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
