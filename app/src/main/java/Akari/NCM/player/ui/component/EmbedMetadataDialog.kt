package Akari.NCM.player.ui.component

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.data.AudioMetadataEmbedder
import Akari.NCM.player.data.EmbeddedNcmMetadata
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

/**
 * 根据本地音频曲目信息生成更易命中网易云搜索的初始关键词。
 */
internal fun buildInitialEmbedSearchQuery(media: PlayableMedia.LocalNcm): String {
    val cleanTitle = media.title
        .replace(Regex("\\.(flac|mp3|m4a|wav|ogg|opus|aac|ncm)$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("^\\d{1,3}[._\\-\\s]+"), "")
        .trim()
    val cleanArtist = media.artist.trim()
    return when {
        cleanTitle.isNotBlank() && cleanArtist.isNotBlank() && !cleanTitle.contains(cleanArtist, ignoreCase = true) ->
            "$cleanTitle $cleanArtist"
        cleanTitle.isNotBlank() -> cleanTitle
        else -> media.title.trim()
    }
}

/**
 * 手动搜索网易云曲目并将歌曲 UID 与完整元数据（歌词、歌手与 UID、专辑与 UID、封面）
 * 无损嵌入本地音频文件的弹窗。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmbedMetadataDialog(
    localMedia: PlayableMedia.LocalNcm,
    ncmApi: NcmApi?,
    onDismiss: () -> Unit,
    onEmbedSuccess: (PlayableMedia.LocalNcm) -> Unit,
    searchSongsProvider: (suspend (String) -> List<PlayableMedia.Online>)? = null,
    embedActionProvider: (suspend (Context, PlayableMedia.LocalNcm, PlayableMedia.Online) -> Result<EmbeddedNcmMetadata>)? = null
) {
    var isEmbedding by remember(localMedia.uri) { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = { if (!isEmbedding) onDismiss() },
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() },
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        Akari.NCM.player.ui.theme.EdgeToEdgeDialogWindowEffect()
        EmbedMetadataSheetContent(
            localMedia = localMedia,
            ncmApi = ncmApi,
            onDismiss = onDismiss,
            onEmbedSuccess = onEmbedSuccess,
            onEmbeddingChanged = { isEmbedding = it },
            searchSongsProvider = searchSongsProvider,
            embedActionProvider = embedActionProvider
        )
    }
}

@Composable
internal fun EmbedMetadataSheetContent(
    localMedia: PlayableMedia.LocalNcm,
    ncmApi: NcmApi?,
    onDismiss: () -> Unit,
    onEmbedSuccess: (PlayableMedia.LocalNcm) -> Unit,
    onEmbeddingChanged: (Boolean) -> Unit = {},
    searchSongsProvider: (suspend (String) -> List<PlayableMedia.Online>)? = null,
    embedActionProvider: (suspend (Context, PlayableMedia.LocalNcm, PlayableMedia.Online) -> Result<EmbeddedNcmMetadata>)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var query by remember(localMedia.uri) { mutableStateOf(buildInitialEmbedSearchQuery(localMedia)) }
    var searchResults by remember(localMedia.uri) { mutableStateOf<List<PlayableMedia.Online>>(emptyList()) }
    var isSearching by remember(localMedia.uri) { mutableStateOf(false) }
    var hasSearched by remember(localMedia.uri) { mutableStateOf(false) }
    var embeddingSongId by remember(localMedia.uri) { mutableStateOf<String?>(null) }
    var errorMessage by remember(localMedia.uri) { mutableStateOf<String?>(null) }

    LaunchedEffect(embeddingSongId) {
        onEmbeddingChanged(embeddingSongId != null)
    }

    val performSearch: () -> Unit = {
        val trimmed = query.trim()
        if (trimmed.isNotEmpty() && !isSearching) {
            scope.launch {
                isSearching = true
                errorMessage = null
                try {
                    val results = searchSongsProvider?.invoke(trimmed)
                        ?: ncmApi?.searchSongs(trimmed, limit = 25)
                        ?: emptyList()
                    searchResults = results
                    hasSearched = true
                } catch (e: Exception) {
                    errorMessage = "搜索失败: ${e.message ?: "请检查网络或 API 配置"}"
                } finally {
                    isSearching = false
                }
            }
        }
    }

    LaunchedEffect(localMedia.uri) {
        if (query.isNotBlank()) {
            performSearch()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.86f)
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 20.dp)
            .testTag("embed_metadata_dialog")
    ) {
            // ── 标题栏 ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (localMedia.hasEmbeddedNcmMetadata) "重新匹配网易云元数据" else "搜索并嵌入网易云元数据",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "当前文件：${localMedia.title}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    enabled = embeddingSongId == null
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭")
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // ── 搜索输入框 ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("embed_metadata_search_input"),
                    placeholder = { Text("输入歌名、歌手或专辑关键词") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    enabled = embeddingSongId == null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { performSearch() }),
                    trailingIcon = {
                        if (query.isNotEmpty() && embeddingSongId == null) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "清空", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                )
                Spacer(modifier = Modifier.width(8.dp))
                FilledTonalIconButton(
                    onClick = performSearch,
                    enabled = query.isNotBlank() && !isSearching && embeddingSongId == null,
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("embed_metadata_search_button")
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = "搜索")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "点击下方搜索结果，将写入网易云歌曲 UID、歌词、歌手及 UID、专辑及 UID 与内嵌封面",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // ── 结果列表 ──
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                when {
                    isSearching -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(32.dp))
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "正在搜索网易云曲库...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    searchResults.isEmpty() && hasSearched -> {
                        Text(
                            text = "未找到匹配曲目，请尝试精简关键词后重新搜索",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("embed_metadata_results_list"),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(searchResults, key = { it.id }) { candidate ->
                                val isThisEmbedding = embeddingSongId == candidate.id
                                val isCurrentUid = localMedia.hasEmbeddedNcmMetadata && localMedia.id == candidate.id
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isCurrentUid) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .testTag("embed_metadata_candidate_${candidate.id}")
                                        .clickable(enabled = embeddingSongId == null) {
                                            scope.launch {
                                                embeddingSongId = candidate.id
                                                errorMessage = null
                                                val embedResult = if (embedActionProvider != null) {
                                                    embedActionProvider.invoke(context, localMedia, candidate)
                                                } else {
                                                    runCatching {
                                                        val (meta, coverBytes) = AudioMetadataEmbedder.fetchCompleteMetadataForSong(
                                                            song = candidate,
                                                            ncmApi = ncmApi,
                                                            allowNetworkFetch = true
                                                        )
                                                        val extHint = resolveExtensionHint(localMedia)
                                                        AudioMetadataEmbedder.embedMetadataIntoUri(
                                                            context = context,
                                                            uri = Uri.parse(localMedia.uri),
                                                            metadata = meta,
                                                            coverBytes = coverBytes,
                                                            extensionHint = extHint
                                                        ).getOrThrow()
                                                    }
                                                }
                                                embedResult.fold(
                                                    onSuccess = { embedded ->
                                                        val updatedLocal = localMedia.copy(
                                                            id = embedded.songId.takeIf { it > 0L }?.toString() ?: candidate.id,
                                                            title = embedded.title.ifBlank { candidate.title },
                                                            artist = embedded.artistDisplay.ifBlank { candidate.artist },
                                                            album = embedded.album.ifBlank { candidate.album },
                                                            coverUrl = embedded.coverUrl?.takeIf { it.isNotBlank() } ?: candidate.coverUrl,
                                                            durationMs = embedded.durationMs.takeIf { it > 0L } ?: candidate.durationMs,
                                                            albumId = embedded.albumId.takeIf { it > 0L } ?: candidate.albumId,
                                                            artistsList = embedded.artists.ifEmpty { candidate.artistsList },
                                                            hasEmbeddedNcmMetadata = true
                                                        )
                                                        embeddingSongId = null
                                                        onEmbedSuccess(updatedLocal)
                                                    },
                                                    onFailure = { err ->
                                                        embeddingSongId = null
                                                        errorMessage = err.message ?: "嵌入元数据失败"
                                                    }
                                                )
                                            }
                                        }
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
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (!candidate.coverUrl.isNullOrBlank()) {
                                                AsyncImage(
                                                    model = candidate.coverUrl,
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

                                        Spacer(modifier = Modifier.width(12.dp))

                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = candidate.title,
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            val subLine = buildString {
                                                append(candidate.artist.ifBlank { "未知歌手" })
                                                if (candidate.album.isNotBlank()) {
                                                    append(" · ")
                                                    append(candidate.album)
                                                }
                                            }
                                            Text(
                                                text = subLine,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = "UID: ${candidate.id}" +
                                                    if (candidate.albumId > 0L) "  ·  专辑UID: ${candidate.albumId}" else "",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }

                                        Spacer(modifier = Modifier.width(8.dp))

                                        when {
                                            isThisEmbedding -> {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(22.dp),
                                                    strokeWidth = 2.5.dp
                                                )
                                            }
                                            isCurrentUid -> {
                                                Icon(
                                                    Icons.Rounded.CheckCircle,
                                                    contentDescription = "已嵌入",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(22.dp)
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
        }
}

private fun resolveExtensionHint(media: PlayableMedia.LocalNcm): String {
    val decoded = runCatching { Uri.decode(media.uri) }.getOrDefault(media.uri)
    val ext = decoded.substringAfterLast('.', "").lowercase()
    return when {
        ext in setOf("flac", "mp3", "m4a", "mp4") -> ext
        media.format == Akari.NCM.player.core.AudioFormat.FLAC -> "flac"
        else -> "mp3"
    }
}
