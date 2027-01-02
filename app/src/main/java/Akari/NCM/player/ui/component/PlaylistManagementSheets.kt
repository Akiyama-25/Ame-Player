package Akari.NCM.player.ui.component

import Akari.NCM.player.data.CustomPlaylist
import Akari.NCM.player.data.DownloadQueueProgress
import Akari.NCM.player.data.DownloadStatus
import Akari.NCM.player.data.DownloadTaskState
import Akari.NCM.player.data.PlayableMediaDTO
import Akari.NCM.player.data.PlaylistSortMode
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage

private val PRESET_PLAYLIST_TAGS = listOf(
    "华语", "欧美", "日语", "韩语", "粤语",
    "流行", "摇滚", "民谣", "电子", "ACG",
    "轻音乐", "治愈", "古风", "古典", "怀旧",
    "夜晚", "学习", "运动"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistMenuBottomSheet(
    playlist: CustomPlaylist,
    isFavoritePlaylist: Boolean,
    isAutoDownloadEnabled: Boolean,
    isWifiOnlyAutoDownload: Boolean,
    canEditInfo: Boolean,
    canTogglePrivacy: Boolean,
    canSortTracks: Boolean,
    undownloadedCount: Int,
    onDismiss: () -> Unit,
    onToggleAutoDownload: (Boolean) -> Unit,
    onDownloadAllClick: () -> Unit,
    onEditInfoClick: () -> Unit,
    onSortTracksClick: () -> Unit,
    onTogglePrivacy: (Boolean) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() },
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        Akari.NCM.player.ui.theme.EdgeToEdgeDialogWindowEffect()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 24.dp)
                .testTag("playlist_menu_sheet")
        ) {
            Text(
                text = "歌单：${playlist.name}",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
            )

            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            )

            if (!playlist.isSystemLocalPlaylist) {
                PlaylistMenuSwitchRow(
                    icon = Icons.Rounded.Downloading,
                    title = if (isWifiOnlyAutoDownload) "Wi-Fi 下自动下载歌曲" else "自动下载歌曲",
                    subtitle = if (isFavoritePlaylist) {
                        "收藏歌单与设置中的「收藏自动下载」联动"
                    } else {
                        "歌单更新后自动下载所有未下载歌曲，可按歌单独立开关"
                    },
                    checked = isAutoDownloadEnabled,
                    onCheckedChange = onToggleAutoDownload,
                    testTag = "switch_playlist_auto_download"
                )

                PlaylistMenuActionRow(
                    icon = Icons.Rounded.Download,
                    title = if (undownloadedCount > 0) "立即下载未下载歌曲 ($undownloadedCount)" else "立即下载未下载歌曲",
                    subtitle = "不受自动下载开关及仅 Wi-Fi 限制，主动开始下载",
                    onClick = {
                        onDismiss()
                        onDownloadAllClick()
                    },
                    testTag = "action_playlist_manual_download"
                )
            }

            if (canEditInfo) {
                PlaylistMenuActionRow(
                    icon = Icons.Rounded.Edit,
                    title = "编辑歌单",
                    subtitle = "更换封面、修改名称、标签与简介",
                    onClick = {
                        onDismiss()
                        onEditInfoClick()
                    },
                    testTag = "action_playlist_edit_info"
                )
            }

            if (canSortTracks) {
                PlaylistMenuActionRow(
                    icon = Icons.Rounded.SwapVert,
                    title = "更改歌曲排序",
                    subtitle = "按条件快捷排序或手动调整顺序",
                    onClick = {
                        onDismiss()
                        onSortTracksClick()
                    },
                    testTag = "action_playlist_sort_tracks"
                )
            }

            if (canTogglePrivacy) {
                PlaylistMenuSwitchRow(
                    icon = if (playlist.isPrivate) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                    title = "设置为隐私歌单",
                    subtitle = if (playlist.isPrivate) "当前仅自己可见" else "当前为公开歌单",
                    checked = playlist.isPrivate,
                    onCheckedChange = onTogglePrivacy,
                    testTag = "switch_playlist_privacy"
                )
            }
        }
    }
}

@Composable
private fun PlaylistMenuActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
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
    }
}

@Composable
private fun PlaylistMenuSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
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
        AmeSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlaylistInfoEditDialog(
    playlist: CustomPlaylist,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (name: String, description: String, tags: List<String>, coverBytes: ByteArray?) -> Unit
) {
    var name by remember(playlist.id) { mutableStateOf(playlist.name) }
    var description by remember(playlist.id) { mutableStateOf(playlist.description) }
    var selectedTags by remember(playlist.id) { mutableStateOf(playlist.tags) }
    var pendingCropCoverUri by remember(playlist.id) { mutableStateOf<Uri?>(null) }
    var croppedCoverBytes by remember(playlist.id) { mutableStateOf<ByteArray?>(null) }
    var showTagPicker by remember { mutableStateOf(false) }

    val croppedCoverPreview = remember(croppedCoverBytes) {
        croppedCoverBytes?.let { bytes ->
            runCatching {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
    }

    val coverPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            pendingCropCoverUri = uri
        }
    }

    pendingCropCoverUri?.let { cropUri ->
        ImageCropDialog(
            imageUri = cropUri,
            title = "裁切歌单封面",
            isCircularCrop = false,
            targetSizePx = 1024,
            onDismiss = { pendingCropCoverUri = null },
            onCropped = { bytes ->
                croppedCoverBytes = bytes
                pendingCropCoverUri = null
            }
        )
    }

    Dialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = { Text("歌单信息", fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss, enabled = !isSaving) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        if (isSaving) {
                            LoadingIndicator(
                                modifier = Modifier
                                    .padding(end = 16.dp)
                                    .size(28.dp)
                            )
                        } else {
                            TextButton(
                                onClick = {
                                    onSave(name.trim(), description.take(1000), selectedTags, croppedCoverBytes)
                                },
                                shapes = ButtonDefaults.shapes(),
                                enabled = name.isNotBlank(),
                                modifier = Modifier.testTag("btn_save_playlist_info")
                            ) {
                                Text(
                                    text = "保存",
                                    fontWeight = FontWeight.Bold,
                                    color = if (name.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                )
                            }
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 更换封面
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(enabled = !isSaving) { coverPickerLauncher.launch("image/*") }
                        .testTag("row_edit_playlist_cover")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "更换封面",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            contentAlignment = Alignment.Center
                        ) {
                            if (croppedCoverPreview != null) {
                                Image(
                                    bitmap = croppedCoverPreview,
                                    contentDescription = "歌单封面",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            } else if (playlist.coverImgUrl != null) {
                                AsyncImage(
                                    model = playlist.coverImgUrl,
                                    contentDescription = "歌单封面",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // 名称
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 40) name = it },
                    label = { Text("名称") },
                    singleLine = true,
                    enabled = !isSaving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_playlist_name"),
                    shape = RoundedCornerShape(14.dp)
                )

                // 标签
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isSaving) { showTagPicker = !showTagPicker },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "标签",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (selectedTags.isEmpty()) "暂无" else selectedTags.joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (showTagPicker) {
                            Text(
                                text = "最多可选择 3 个标签（已选 ${selectedTags.size}/3）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                PRESET_PLAYLIST_TAGS.forEach { tag ->
                                    val isSelected = tag in selectedTags
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = {
                                            selectedTags = if (isSelected) {
                                                selectedTags - tag
                                            } else if (selectedTags.size < 3) {
                                                selectedTags + tag
                                            } else {
                                                selectedTags
                                            }
                                        },
                                        label = { Text(tag, fontSize = 12.sp) }
                                    )
                                }
                            }
                        }
                    }
                }

                // 简介（上限 1000 字）
                Column(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = description,
                        onValueChange = { if (it.length <= 1000) description = it },
                        label = { Text("简介") },
                        placeholder = { Text("简单介绍一下") },
                        minLines = 5,
                        maxLines = 10,
                        enabled = !isSaving,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_playlist_description"),
                        shape = RoundedCornerShape(14.dp)
                    )
                    Text(
                        text = "${description.length} / 1000",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .align(Alignment.End)
                            .padding(top = 4.dp, end = 4.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlaylistSortBottomSheet(
    playlist: CustomPlaylist,
    onDismiss: () -> Unit,
    onApplyQuickSort: (PlaylistSortMode) -> Unit,
    onSaveCustomOrder: (List<PlayableMediaDTO>) -> Unit
) {
    var workingSongs by remember(playlist.id, playlist.songs) { mutableStateOf(playlist.songs) }
    var hasManualChanges by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() },
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        Akari.NCM.player.ui.theme.EdgeToEdgeDialogWindowEffect()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .testTag("playlist_sort_sheet")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "更改歌曲排序",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (hasManualChanges) {
                    FilledTonalButton(
                        onClick = {
                            onSaveCustomOrder(workingSongs)
                            onDismiss()
                        },
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.testTag("btn_save_custom_sort")
                    ) {
                        Text("保存顺序")
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "快捷排序",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PlaylistSortMode.entries.forEach { mode ->
                    AssistChip(
                        onClick = {
                            onApplyQuickSort(mode)
                            onDismiss()
                        },
                        label = { Text(mode.label, fontSize = 12.sp) }
                    )
                }
            }

            if (workingSongs.isNotEmpty()) {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "手动调整顺序（点击箭头移动，完成后点击右上角保存）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    itemsIndexed(workingSongs, key = { index, item -> "${index}_${item.id}" }) { index, song ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${index + 1}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(28.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = song.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = song.artist,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        if (index > 0) {
                                            val mutable = workingSongs.toMutableList()
                                            val moved = mutable.removeAt(index)
                                            mutable.add(0, moved)
                                            workingSongs = mutable
                                            hasManualChanges = true
                                        }
                                    },
                                    enabled = index > 0,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Rounded.VerticalAlignTop, contentDescription = "置顶", modifier = Modifier.size(18.dp))
                                }
                                IconButton(
                                    onClick = {
                                        if (index > 0) {
                                            val mutable = workingSongs.toMutableList()
                                            val moved = mutable.removeAt(index)
                                            mutable.add(index - 1, moved)
                                            workingSongs = mutable
                                            hasManualChanges = true
                                        }
                                    },
                                    enabled = index > 0,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "上移", modifier = Modifier.size(18.dp))
                                }
                                IconButton(
                                    onClick = {
                                        if (index < workingSongs.lastIndex) {
                                            val mutable = workingSongs.toMutableList()
                                            val moved = mutable.removeAt(index)
                                            mutable.add(index + 1, moved)
                                            workingSongs = mutable
                                            hasManualChanges = true
                                        }
                                    },
                                    enabled = index < workingSongs.lastIndex,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Rounded.ArrowDownward, contentDescription = "下移", modifier = Modifier.size(18.dp))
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
fun DownloadQueuePinnedBanner(
    queueProgress: DownloadQueueProgress,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val progressFraction = if (queueProgress.totalCount > 0) {
        (queueProgress.completedCount.toFloat() / queueProgress.totalCount.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("downloaded_playlist_queue_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (queueProgress.hasActiveTasks) Icons.Rounded.Downloading else Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (queueProgress.hasActiveTasks) {
                            queueProgress.formatSummary()
                        } else {
                            "下载队列有 ${queueProgress.failedCount} 首失败"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val sub = buildString {
                        if (!queueProgress.currentSongTitle.isNullOrBlank()) {
                            append("正在下载：${queueProgress.currentSongTitle}")
                        }
                        if (queueProgress.failedCount > 0) {
                            if (isNotEmpty()) append(" · ")
                            append("失败 ${queueProgress.failedCount} 首")
                        }
                    }
                    if (sub.isNotBlank()) {
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "查看下载队列"
                )
            }

            if (queueProgress.hasActiveTasks) {
                LinearWavyProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.16f)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadQueueStatusSheet(
    queueProgress: DownloadQueueProgress,
    tasks: List<DownloadTaskState>,
    onDismiss: () -> Unit,
    onCancelTask: (String) -> Unit,
    onCancelAll: () -> Unit,
    onRetryFailed: () -> Unit,
    onClearFailed: () -> Unit
) {
    val downloadingTasks = remember(tasks) { tasks.filter { it.status == DownloadStatus.DOWNLOADING } }
    val queuedTasks = remember(tasks) { tasks.filter { it.status == DownloadStatus.QUEUED } }
    val failedTasks = remember(tasks) { tasks.filter { it.status == DownloadStatus.FAILED } }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() },
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        Akari.NCM.player.ui.theme.EdgeToEdgeDialogWindowEffect()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .testTag("download_queue_status_sheet")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "下载队列状态",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (queueProgress.hasActiveTasks) {
                            queueProgress.formatSummary()
                        } else if (failedTasks.isNotEmpty()) {
                            "共 ${failedTasks.size} 首下载失败"
                        } else {
                            "当前无进行中的下载任务"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (failedTasks.isNotEmpty()) {
                        FilledTonalButton(
                            onClick = onRetryFailed,
                            shapes = ButtonDefaults.shapes(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("重试失败", fontSize = 12.sp)
                        }
                    }
                    if (downloadingTasks.isNotEmpty() || queuedTasks.isNotEmpty()) {
                        TextButton(onClick = onCancelAll, shapes = ButtonDefaults.shapes()) {
                            Text("全部取消", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                        }
                    } else if (failedTasks.isNotEmpty()) {
                        TextButton(onClick = onClearFailed, shapes = ButtonDefaults.shapes()) {
                            Text("清空记录", fontSize = 12.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (tasks.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "暂无下载任务",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (downloadingTasks.isNotEmpty()) {
                        item(key = "header_downloading") {
                            Text(
                                text = "正在下载 (${downloadingTasks.size})",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        items(downloadingTasks, key = { "dl_${it.songId}" }) { task ->
                            DownloadTaskRow(task = task, onCancel = { onCancelTask(task.songId) })
                        }
                    }

                    if (queuedTasks.isNotEmpty()) {
                        item(key = "header_queued") {
                            Text(
                                text = "等待下载 (${queuedTasks.size})",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                        items(queuedTasks, key = { "q_${it.songId}" }) { task ->
                            DownloadTaskRow(task = task, onCancel = { onCancelTask(task.songId) })
                        }
                    }

                    if (failedTasks.isNotEmpty()) {
                        item(key = "header_failed") {
                            Text(
                                text = "下载失败 (${failedTasks.size})",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                        items(failedTasks, key = { "fail_${it.songId}" }) { task ->
                            DownloadTaskRow(task = task, onCancel = { onCancelTask(task.songId) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadTaskRow(
    task: DownloadTaskState,
    onCancel: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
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
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = when (task.status) {
                        DownloadStatus.DOWNLOADING -> {
                            val pct = (task.progress * 100f).toInt().coerceIn(0, 100)
                            "${task.artist} · ${task.targetQuality.label} · $pct%"
                        }
                        DownloadStatus.QUEUED -> "${task.artist} · 等待中 (${task.targetQuality.label})"
                        DownloadStatus.FAILED -> task.errorMessage ?: "下载失败"
                        DownloadStatus.COMPLETED -> "${task.artist} · 已完成"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (task.status == DownloadStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "取消任务",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (task.status == DownloadStatus.DOWNLOADING) {
                LinearWavyProgressIndicator(
                    progress = { task.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
