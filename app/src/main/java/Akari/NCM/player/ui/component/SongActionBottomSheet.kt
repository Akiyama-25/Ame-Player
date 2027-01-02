package Akari.NCM.player.ui.component

import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.data.CustomPlaylist
import Akari.NCM.player.ui.theme.EdgeToEdgeDialogWindowEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.ManageSearch
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongActionBottomSheet(
    media: PlayableMedia,
    currentPlaylist: CustomPlaylist? = null,
    isFavorite: Boolean,
    showFavoriteAction: Boolean = true,
    showDownloadAction: Boolean = false,
    isDownloaded: Boolean = false,
    isDownloading: Boolean = false,
    showEmbedMetadataAction: Boolean = false,
    hasEmbeddedMetadata: Boolean = false,
    showWikiAction: Boolean = false,
    showCommentsAction: Boolean = false,
    showUploadToCloudAction: Boolean = false,
    onDismiss: () -> Unit,
    onPlayNext: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onDownloadClick: (() -> Unit)? = null,
    onEmbedMetadataClick: (() -> Unit)? = null,
    onWikiClick: (() -> Unit)? = null,
    onCommentsClick: (() -> Unit)? = null,
    onUploadToCloudClick: (() -> Unit)? = null,
    onWatchMv: (() -> Unit)? = null,
    onRemoveFromCurrentPlaylist: (() -> Unit)? = null
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() },
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        EdgeToEdgeDialogWindowEffect()
        SongActionSheetContent(
            media = media,
            currentPlaylist = currentPlaylist,
            isFavorite = isFavorite,
            showFavoriteAction = showFavoriteAction,
            showDownloadAction = showDownloadAction,
            isDownloaded = isDownloaded,
            isDownloading = isDownloading,
            showEmbedMetadataAction = showEmbedMetadataAction,
            hasEmbeddedMetadata = hasEmbeddedMetadata,
            showWikiAction = showWikiAction,
            showCommentsAction = showCommentsAction,
            showUploadToCloudAction = showUploadToCloudAction,
            onDismiss = onDismiss,
            onPlayNext = onPlayNext,
            onToggleFavorite = onToggleFavorite,
            onAddToPlaylist = onAddToPlaylist,
            onDownloadClick = onDownloadClick,
            onEmbedMetadataClick = onEmbedMetadataClick,
            onWikiClick = onWikiClick,
            onCommentsClick = onCommentsClick,
            onUploadToCloudClick = onUploadToCloudClick,
            onWatchMv = onWatchMv,
            onRemoveFromCurrentPlaylist = onRemoveFromCurrentPlaylist
        )
    }
}

@Composable
internal fun SongActionSheetContent(
    media: PlayableMedia,
    currentPlaylist: CustomPlaylist? = null,
    isFavorite: Boolean,
    showFavoriteAction: Boolean = true,
    showDownloadAction: Boolean = false,
    isDownloaded: Boolean = false,
    isDownloading: Boolean = false,
    showEmbedMetadataAction: Boolean = false,
    hasEmbeddedMetadata: Boolean = false,
    showWikiAction: Boolean = false,
    showCommentsAction: Boolean = false,
    showUploadToCloudAction: Boolean = false,
    onDismiss: () -> Unit,
    onPlayNext: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onDownloadClick: (() -> Unit)? = null,
    onEmbedMetadataClick: (() -> Unit)? = null,
    onWikiClick: (() -> Unit)? = null,
    onCommentsClick: (() -> Unit)? = null,
    onUploadToCloudClick: (() -> Unit)? = null,
    onWatchMv: (() -> Unit)? = null,
    onRemoveFromCurrentPlaylist: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 24.dp)
    ) {
        // ── 歌曲 Header 卡片 ─────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                if (!media.coverUrl.isNullOrBlank()) {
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
                        modifier = Modifier.size(28.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "歌曲 : ${media.title}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = media.artist.ifBlank { "未知歌手" } + if (media.album.isNotBlank()) " · ${media.album}" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )

        SongActionItem(
            icon = Icons.AutoMirrored.Rounded.QueueMusic,
            title = "下一首播放",
            onClick = {
                onPlayNext()
                onDismiss()
            }
        )

        if (showFavoriteAction) {
            SongActionItem(
                icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                iconTint = if (isFavorite) Color(0xFFE53935) else MaterialTheme.colorScheme.onSurface,
                title = if (isFavorite) "取消喜欢" else "添加喜欢",
                onClick = {
                    onToggleFavorite()
                    onDismiss()
                }
            )
        }

        SongActionItem(
            icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
            title = "收藏到歌单",
            onClick = {
                onDismiss()
                onAddToPlaylist()
            }
        )

        if (showDownloadAction && onDownloadClick != null) {
            SongActionItem(
                icon = if (isDownloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                iconTint = if (isDownloaded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                title = when {
                    isDownloading -> "正在下载音频..."
                    isDownloaded -> "重新下载音频 (已下载)"
                    else -> "下载音频"
                },
                enabled = !isDownloading,
                modifier = Modifier.testTag("song_action_download"),
                onClick = {
                    onDismiss()
                    onDownloadClick()
                }
            )
        }

        if (showWikiAction && onWikiClick != null) {
            SongActionItem(
                icon = Icons.Rounded.AutoStories,
                title = "歌曲百科",
                modifier = Modifier.testTag("song_action_wiki"),
                onClick = {
                    onDismiss()
                    onWikiClick()
                }
            )
        }

        if (showCommentsAction && onCommentsClick != null) {
            SongActionItem(
                icon = Icons.Rounded.ChatBubbleOutline,
                title = "查看评论",
                modifier = Modifier.testTag("song_action_comments"),
                onClick = {
                    onDismiss()
                    onCommentsClick()
                }
            )
        }

        if (showUploadToCloudAction && onUploadToCloudClick != null) {
            SongActionItem(
                icon = Icons.Rounded.CloudUpload,
                title = "上传到网易云云盘",
                modifier = Modifier.testTag("song_action_upload_cloud"),
                onClick = {
                    onDismiss()
                    onUploadToCloudClick()
                }
            )
        }

        if (onWatchMv != null && media is PlayableMedia.Online && media.mvId > 0L) {
            SongActionItem(
                icon = Icons.Rounded.SmartDisplay,
                title = "观看 MV",
                modifier = Modifier.testTag("song_action_watch_mv"),
                onClick = {
                    onDismiss()
                    onWatchMv()
                }
            )
        }

        if (showEmbedMetadataAction && onEmbedMetadataClick != null) {
            SongActionItem(
                icon = Icons.Rounded.ManageSearch,
                iconTint = if (hasEmbeddedMetadata) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                title = if (hasEmbeddedMetadata) "重新匹配并嵌入网易云元数据" else "搜索并嵌入网易云元数据",
                modifier = Modifier.testTag("song_action_embed_metadata"),
                onClick = {
                    onDismiss()
                    onEmbedMetadataClick()
                }
            )
        }

        val isFavoritePlaylist = currentPlaylist?.let {
            it.name.contains("喜欢的音乐") || it.name.contains("My Favorite") || it.name.contains("红心歌单")
        } ?: false
        val isCanRemove = onRemoveFromCurrentPlaylist != null && !isFavoritePlaylist

        SongActionItem(
            icon = Icons.Rounded.DeleteOutline,
            title = if (isFavoritePlaylist) "移出当前歌单 (在喜欢歌单中禁用)" else "移出当前歌单",
            enabled = isCanRemove,
            onClick = {
                if (isCanRemove) {
                    onRemoveFromCurrentPlaylist?.invoke()
                    onDismiss()
                }
            }
        )
    }
}

@Composable
private fun SongActionItem(
    icon: ImageVector,
    title: String,
    iconTint: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    ListItem(
        colors = ListItemDefaults.colors(
            containerColor = Color.Transparent
        ),
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick),
        leadingContent = {
            Icon(
                icon,
                contentDescription = null,
                tint = if (enabled) iconTint else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                modifier = Modifier.size(24.dp)
            )
        },
        headlineContent = {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
            )
        }
    )
}
