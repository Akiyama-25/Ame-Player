package Akari.NCM.player.ui.component

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.data.CustomPlaylist
import Akari.NCM.player.data.PlaylistManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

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
            val isSystemVirtualPlaylist = playlist.ncmPlaylistId == PlaylistManager.LOCAL_FOLDER_PLAYLIST_ID ||
                playlist.ncmPlaylistId == PlaylistManager.DOWNLOADED_PLAYLIST_ID
            !excludedByLocalId && !excludedByNcmId && !isSystemVirtualPlaylist
        }
    }
    val canAddToCloud = remember(songs, allPlaylists) {
        playlistManager.canAddAllToCloudPlaylist(songs)
    }
    var showCreateDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }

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
                                text = "包含无法匹配云端 UID 的本地歌曲，已禁用添加到云端歌单",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Surface(
                    onClick = { showCreateDialog = true },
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
                            val isCloudDisabled = playlist.isCloudPlaylist && !canAddToCloud
                            PlaylistItem(
                                playlist = playlist,
                                enabled = !isCloudDisabled,
                                disabledReason = if (isCloudDisabled) "包含未匹配云端 UID 的歌曲" else null,
                                onClick = {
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

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("创建歌单", fontWeight = FontWeight.ExtraBold) },
            text = {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    label = { Text("歌单名称") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                AdaptiveButtonGroup(
                    buttons = listOf(
                        AdaptiveButtonSpec(
                            text = "创建并添加",
                            onClick = {
                                if (newPlaylistName.isNotBlank()) {
                                    val created = playlistManager.createPlaylist(newPlaylistName)
                                    val addedCount = playlistManager.addSongsToPlaylist(created.id, songs)
                                    onAdded(created.name, addedCount)
                                    showCreateDialog = false
                                    onDismiss()
                                }
                            },
                            style = ExpressiveButtonStyle.FILLED
                        ),
                        AdaptiveButtonSpec(
                            text = "取消",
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
    enabled: Boolean = true,
    disabledReason: String? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.45f)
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
                text = disabledReason ?: "${playlist.songs.size} 首歌曲",
                style = MaterialTheme.typography.bodySmall,
                color = if (disabledReason != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
