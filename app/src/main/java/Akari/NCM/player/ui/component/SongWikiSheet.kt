package Akari.NCM.player.ui.component

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.api.NcmWikiCommentApi
import Akari.NCM.player.core.OnlinePlaylistTarget
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.wiki.SongWikiData
import Akari.NCM.player.core.wiki.SongWikiRelatedPlaylist
import Akari.NCM.player.core.wiki.SongWikiResult
import Akari.NCM.player.core.wiki.SongWikiSimilarSong
import Akari.NCM.player.ui.theme.EdgeToEdgeDialogWindowEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PeopleOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SongWikiSheet(
    songId: Long,
    title: String,
    artist: String,
    album: String = "",
    coverUrl: String? = null,
    ncmApi: NcmApi,
    onDismiss: () -> Unit,
    onOpenComments: (() -> Unit)? = null,
    onPlaySimilarSong: ((PlayableMedia.Online) -> Unit)? = null,
    onOpenRelatedPlaylist: ((OnlinePlaylistTarget) -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp

    var result by remember(songId) { mutableStateOf<SongWikiResult?>(null) }
    var isLoading by remember(songId) { mutableStateOf(true) }
    var reloadKey by remember(songId) { mutableIntStateOf(0) }

    LaunchedEffect(songId, reloadKey) {
        isLoading = true
        result = NcmWikiCommentApi.getSongWiki(
            ncmApi = ncmApi,
            songId = songId,
            fallbackTitle = title,
            fallbackArtist = artist,
            fallbackAlbum = album,
            fallbackCoverUrl = coverUrl,
            forceRefresh = reloadKey > 0
        )
        isLoading = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        EdgeToEdgeDialogWindowEffect()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = screenHeight * 0.88f)
                .navigationBarsPadding()
                .testTag("song_wiki_sheet")
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    val resolvedCover = (result as? SongWikiResult.Success)?.data?.coverUrl ?: coverUrl
                    if (!resolvedCover.isNullOrBlank()) {
                        AsyncImage(
                            model = resolvedCover,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(
                            Icons.Rounded.AutoStories,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title.ifBlank { "歌曲百科" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = artist.ifBlank { "未知歌手" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (onOpenComments != null) {
                    IconButton(
                        onClick = {
                            onDismiss()
                            onOpenComments()
                        },
                        modifier = Modifier.testTag("wiki_open_comments_btn")
                    ) {
                        Icon(
                            Icons.Rounded.ChatBubbleOutline,
                            contentDescription = "查看评论",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                IconButton(
                    onClick = { reloadKey++ },
                    enabled = !isLoading
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = "刷新",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(240.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
                result is SongWikiResult.NotAvailable -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "暂无该歌曲的百科信息",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                result is SongWikiResult.Failed -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 40.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = (result as SongWikiResult.Failed).message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        FilledTonalButton(onClick = { reloadKey++ }) {
                            Text("重试")
                        }
                    }
                }
                result is SongWikiResult.Success -> {
                    SongWikiContentBody(
                        wiki = (result as SongWikiResult.Success).data,
                        onPlaySimilarSong = { song ->
                            onPlaySimilarSong?.invoke(song.toPlayableMedia())
                        },
                        onOpenRelatedPlaylist = { pl ->
                            onOpenRelatedPlaylist?.invoke(
                                OnlinePlaylistTarget(
                                    id = pl.playlistId,
                                    title = pl.name,
                                    coverImgUrl = pl.coverUrl.orEmpty(),
                                    playCount = pl.playCount
                                )
                            )
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SongWikiContentBody(
    wiki: SongWikiData,
    onPlaySimilarSong: (SongWikiSimilarSong) -> Unit,
    onOpenRelatedPlaylist: (SongWikiRelatedPlaylist) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. 基础档案（曲风 / 标签 / 语种 / BPM / 发行时间 / 发行公司 / 副歌区间）
        val hasBasicMeta = wiki.genres.isNotEmpty() || wiki.tags.isNotEmpty() ||
            !wiki.language.isNullOrBlank() || wiki.bpm != null ||
            wiki.publishTimeMs != null || !wiki.albumCompany.isNullOrBlank() ||
            wiki.album.isNotBlank() || (wiki.chorusStartMs != null && wiki.chorusEndMs != null)

        if (hasBasicMeta) {
            item(key = "wiki_basic") {
                WikiSectionCard(title = "音乐档案", icon = Icons.Rounded.MusicNote) {
                    val chips = (wiki.genres + wiki.tags).distinct()
                    if (chips.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            chips.forEach { tag ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f)
                                ) {
                                    Text(
                                        text = tag,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }

                    if (wiki.album.isNotBlank()) WikiKeyValueRow("专辑", wiki.album)
                    wiki.language?.let { WikiKeyValueRow("语种", it) }
                    wiki.bpm?.let { WikiKeyValueRow("BPM", "$it") }
                    wiki.publishTimeMs?.takeIf { it > 0L }?.let { ts ->
                        val dateStr = remember(ts) {
                            SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(ts))
                        }
                        WikiKeyValueRow("发行时间", dateStr)
                    }
                    wiki.albumCompany?.takeIf { it.isNotBlank() }?.let { WikiKeyValueRow("发行公司", it) }
                    if (wiki.chorusStartMs != null && wiki.chorusEndMs != null) {
                        WikiKeyValueRow(
                            "副歌片段",
                            "${formatWikiMs(wiki.chorusStartMs)} - ${formatWikiMs(wiki.chorusEndMs)}"
                        )
                    }
                }
            }
        }

        // 2. 回忆坐标（登录态专属）
        wiki.musicMemory?.takeIf { it.hasContent }?.let { memory ->
            item(key = "wiki_memory") {
                WikiSectionCard(title = "回忆坐标", icon = Icons.Rounded.History) {
                    if (memory.firstListenDate.isNotBlank()) {
                        val seasonPart = listOf(memory.season, memory.period)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                        val value = if (seasonPart.isNotBlank()) {
                            "${memory.firstListenDate} ($seasonPart)"
                        } else {
                            memory.firstListenDate
                        }
                        WikiKeyValueRow("初次相遇", value)
                    }
                    if (memory.playCount > 0) {
                        val countStr = if (memory.playCountText.isNotBlank()) {
                            "${memory.playCount} 次 · ${memory.playCountText}"
                        } else {
                            "${memory.playCount} 次"
                        }
                        WikiKeyValueRow("累计聆听", countStr)
                    }
                }
            }
        }

        // 3. 创作团队
        if (wiki.creatorRoles.isNotEmpty()) {
            item(key = "wiki_creators") {
                WikiSectionCard(title = "创作团队", icon = Icons.Rounded.PeopleOutline) {
                    wiki.creatorRoles.forEach { role ->
                        WikiKeyValueRow(role.roleName, role.names.joinToString(" / "))
                    }
                }
            }
        }

        // 4. 获奖与出处
        if (wiki.awards.isNotEmpty() || wiki.appearances.isNotEmpty()) {
            item(key = "wiki_awards") {
                val heading = if (!wiki.awardTotalText.isNullOrBlank()) {
                    "荣誉与出处 (${wiki.awardTotalText})"
                } else {
                    "荣誉与出处"
                }
                WikiSectionCard(title = heading, icon = Icons.Rounded.EmojiEvents) {
                    wiki.awards.forEach { award ->
                        Text(
                            text = "• $award",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }
                    if (wiki.appearances.isNotEmpty()) {
                        if (wiki.awards.isNotEmpty()) Spacer(Modifier.height(6.dp))
                        WikiKeyValueRow("作品出处", wiki.appearances.joinToString(" / "))
                    }
                }
            }
        }

        // 5. 相似歌曲
        if (wiki.similarSongs.isNotEmpty()) {
            item(key = "wiki_similar_songs") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "相似歌曲",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    wiki.similarSongs.take(6).forEach { similar ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPlaySimilarSong(similar) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (!similar.coverUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = similar.coverUrl,
                                            contentDescription = null,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                    } else {
                                        Icon(
                                            Icons.Rounded.MusicNote,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = similar.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (similar.artist.isNotBlank()) {
                                        Text(
                                            text = similar.artist,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Icon(
                                    Icons.Rounded.PlayArrow,
                                    contentDescription = "播放",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 6. 相关歌单
        if (wiki.relatedPlaylists.isNotEmpty()) {
            item(key = "wiki_related_playlists") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "包含这首歌的歌单",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(wiki.relatedPlaylists, key = { it.playlistId }) { pl ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier
                                    .width(136.dp)
                                    .clickable { onOpenRelatedPlaylist(pl) }
                            ) {
                                Column(modifier = Modifier.padding(8.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(120.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (!pl.coverUrl.isNullOrBlank()) {
                                            AsyncImage(
                                                model = pl.coverUrl,
                                                contentDescription = null,
                                                modifier = Modifier.fillMaxSize(),
                                                contentScale = ContentScale.Crop
                                            )
                                        } else {
                                            Icon(
                                                Icons.Rounded.MusicNote,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = pl.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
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

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun WikiSectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun WikiKeyValueRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(68.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
}

private fun formatWikiMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format("%02d:%02d", min, sec)
}
