package Akari.NCM.player.ui.component

import Akari.NCM.player.api.AvailableSongQuality
import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.QualityLevel
import Akari.NCM.player.core.VipTier
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 音频下载前的目标音质询问弹窗：
 * 先向云端请求该歌曲所有实际可用的音质档位（含文件大小/采样率/比特率），
 * 获取后再按「特殊音质置顶、普通音质由高到低」向用户展示可用音质列表，
 * 为已下载的音质做出额外标记，并预选最匹配用户「默认下载音质」的已解锁档位。
 */
@Composable
fun DownloadQualitySelectionDialog(
    song: PlayableMedia,
    defaultQuality: QualityLevel,
    userVipTier: VipTier,
    isAlreadyDownloaded: Boolean = false,
    downloadedQualities: Set<QualityLevel> = emptySet(),
    specialFallbackTarget: QualityLevel = QualityLevel.DEFAULT_SPECIAL_FALLBACK,
    loadAvailableQualities: suspend () -> List<AvailableSongQuality>,
    onConfirmDownload: (QualityLevel) -> Unit,
    onDismiss: () -> Unit
) {
    var retryCounter by remember(song.id) { mutableIntStateOf(0) }
    var isLoading by remember(song.id) { mutableStateOf(true) }
    var loadError by remember(song.id) { mutableStateOf<String?>(null) }
    var availableQualities by remember(song.id) { mutableStateOf<List<AvailableSongQuality>>(emptyList()) }
    var selectedQuality by remember(song.id) { mutableStateOf<QualityLevel?>(null) }

    LaunchedEffect(song.id, retryCounter, defaultQuality, userVipTier, specialFallbackTarget) {
        isLoading = true
        loadError = null
        try {
            val fetched = withContext(Dispatchers.IO) { loadAvailableQualities() }
                .sortedBy { QualityLevel.displayOrderIndex(it.quality) }
            availableQualities = fetched
            if (fetched.isEmpty()) {
                selectedQuality = null
                loadError = "未能从云端获取到该歌曲的可用音质，请检查网络后重试"
            } else {
                selectedQuality = pickInitialDownloadQuality(
                    available = fetched,
                    preferredDefault = defaultQuality,
                    userVipTier = userVipTier,
                    specialFallbackTarget = specialFallbackTarget
                )
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            availableQualities = emptyList()
            selectedQuality = null
            loadError = "获取云端可用音质失败：${e.message ?: "请检查网络连接"}"
        } finally {
            isLoading = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("download_quality_dialog"),
        title = {
            Column {
                Text(
                    text = if (isAlreadyDownloaded) "选择重新下载音质" else "选择下载音质",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = buildString {
                        append(song.title)
                        if (song.artist.isNotBlank()) append(" - ${song.artist}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "当前账号权益: ${userVipTier.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            SongQualityDialogBody(
                isLoading = isLoading,
                loadError = loadError,
                availableQualities = availableQualities,
                selectedQuality = selectedQuality,
                currentPlayingQuality = null,
                userVipTier = userVipTier,
                downloadedQualities = downloadedQualities,
                optionTagPrefix = "download_quality_option_",
                downloadedBadgeTagPrefix = "download_quality_downloaded_badge_",
                currentBadgeTagPrefix = "download_quality_current_badge_",
                loadingTag = "download_quality_loading",
                errorTag = "download_quality_error",
                retryButtonTag = "btn_retry_download_qualities",
                emptyUnlockedMessage = "当前账号权益暂无可下载的音质档位",
                onSelectQuality = { selectedQuality = it },
                onRetry = { retryCounter++ }
            )
        },
        confirmButton = {
            AdaptiveButtonGroup(
                buttons = listOf(
                    AdaptiveButtonSpec(
                        text = if (isAlreadyDownloaded) "重新下载" else "开始下载",
                        onClick = { selectedQuality?.let(onConfirmDownload) },
                        style = ExpressiveButtonStyle.FILLED,
                        enabled = !isLoading && selectedQuality != null,
                        testTag = "btn_confirm_download_quality"
                    ),
                    AdaptiveButtonSpec(
                        text = "取消",
                        onClick = onDismiss,
                        style = ExpressiveButtonStyle.TONAL,
                        testTag = "btn_cancel_download_quality"
                    )
                )
            )
        }
    )
}

/**
 * 播放页进度条下方音质控制弹窗：
 * 查看当前歌曲云端实际可用的音质档位（含已下载音质标记与当前播放标记），
 * 选择后立即重新请求当前歌曲并同步修改当前网络环境对应的默认播放音质。
 */
@Composable
fun PlaybackQualitySelectionDialog(
    song: PlayableMedia,
    currentPlayingQuality: QualityLevel?,
    defaultQuality: QualityLevel,
    userVipTier: VipTier,
    downloadedQualities: Set<QualityLevel> = emptySet(),
    specialFallbackTarget: QualityLevel = QualityLevel.DEFAULT_SPECIAL_FALLBACK,
    networkHint: String? = null,
    loadAvailableQualities: suspend () -> List<AvailableSongQuality>,
    onConfirmQuality: (QualityLevel) -> Unit,
    onDismiss: () -> Unit
) {
    var retryCounter by remember(song.id) { mutableIntStateOf(0) }
    var isLoading by remember(song.id) { mutableStateOf(true) }
    var loadError by remember(song.id) { mutableStateOf<String?>(null) }
    var availableQualities by remember(song.id) { mutableStateOf<List<AvailableSongQuality>>(emptyList()) }
    var selectedQuality by remember(song.id) { mutableStateOf<QualityLevel?>(null) }

    LaunchedEffect(song.id, retryCounter, currentPlayingQuality, defaultQuality, userVipTier, specialFallbackTarget) {
        isLoading = true
        loadError = null
        try {
            val fetched = withContext(Dispatchers.IO) { loadAvailableQualities() }
                .sortedBy { QualityLevel.displayOrderIndex(it.quality) }
            availableQualities = fetched
            if (fetched.isEmpty()) {
                selectedQuality = null
                loadError = "未能从云端获取到该歌曲的可用音质，请检查网络后重试"
            } else {
                selectedQuality = pickInitialPlaybackQuality(
                    available = fetched,
                    currentPlayingQuality = currentPlayingQuality,
                    preferredDefault = defaultQuality,
                    userVipTier = userVipTier,
                    specialFallbackTarget = specialFallbackTarget
                )
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            availableQualities = emptyList()
            selectedQuality = null
            loadError = "获取云端可用音质失败：${e.message ?: "请检查网络连接"}"
        } finally {
            isLoading = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("playback_quality_dialog"),
        title = {
            Column {
                Text(
                    text = "切换播放音质",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = buildString {
                        append(song.title)
                        if (song.artist.isNotBlank()) append(" - ${song.artist}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "当前账号权益: ${userVipTier.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                if (!networkHint.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = networkHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        text = {
            SongQualityDialogBody(
                isLoading = isLoading,
                loadError = loadError,
                availableQualities = availableQualities,
                selectedQuality = selectedQuality,
                currentPlayingQuality = currentPlayingQuality,
                userVipTier = userVipTier,
                downloadedQualities = downloadedQualities,
                optionTagPrefix = "playback_quality_option_",
                downloadedBadgeTagPrefix = "playback_quality_downloaded_badge_",
                currentBadgeTagPrefix = "playback_quality_current_badge_",
                loadingTag = "playback_quality_loading",
                errorTag = "playback_quality_error",
                retryButtonTag = "btn_retry_playback_qualities",
                emptyUnlockedMessage = "当前账号权益暂无可切换的音质档位",
                onSelectQuality = { selectedQuality = it },
                onRetry = { retryCounter++ }
            )
        },
        confirmButton = {
            AdaptiveButtonGroup(
                buttons = listOf(
                    AdaptiveButtonSpec(
                        text = "切换音质",
                        onClick = { selectedQuality?.let(onConfirmQuality) },
                        style = ExpressiveButtonStyle.FILLED,
                        enabled = !isLoading && selectedQuality != null,
                        testTag = "btn_confirm_playback_quality"
                    ),
                    AdaptiveButtonSpec(
                        text = "取消",
                        onClick = onDismiss,
                        style = ExpressiveButtonStyle.TONAL,
                        testTag = "btn_cancel_playback_quality"
                    )
                )
            )
        }
    )
}

private enum class QualityDialogBodyState {
    LOADING,
    ERROR,
    CONTENT
}

@Composable
private fun SongQualityDialogBody(
    isLoading: Boolean,
    loadError: String?,
    availableQualities: List<AvailableSongQuality>,
    selectedQuality: QualityLevel?,
    currentPlayingQuality: QualityLevel?,
    userVipTier: VipTier,
    downloadedQualities: Set<QualityLevel>,
    optionTagPrefix: String,
    downloadedBadgeTagPrefix: String,
    currentBadgeTagPrefix: String,
    loadingTag: String,
    errorTag: String,
    retryButtonTag: String,
    emptyUnlockedMessage: String,
    onSelectQuality: (QualityLevel) -> Unit,
    onRetry: () -> Unit
) {
    // 注意：不能在 Material3 AlertDialog 的 text 槽位内对可滚动 Column 使用 animateContentSize，
    // 否则 Dialog 窗口每帧重算 maxHeight 会反复重启动画，导致弹窗缓慢拉长约 25 秒。
    // 使用 Crossfade 让弹窗一次性按最终高度测量展开，同时保留平滑的内容淡入过渡。
    val bodyState = when {
        isLoading -> QualityDialogBodyState.LOADING
        loadError != null -> QualityDialogBodyState.ERROR
        else -> QualityDialogBodyState.CONTENT
    }
    Crossfade(
        targetState = bodyState,
        animationSpec = tween(
            durationMillis = 240,
            easing = FastOutSlowInEasing
        ),
        label = "SongQualityDialogBodyCrossfade",
        modifier = Modifier.fillMaxWidth()
    ) { state ->
        when (state) {
            QualityDialogBodyState.LOADING -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp)
                        .testTag(loadingTag),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                    Text(
                        text = "正在向云端查询该歌曲所有可用音质...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            QualityDialogBodyState.ERROR -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp)
                        .testTag(errorTag),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = loadError.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    FilledTonalButton(
                        onClick = onRetry,
                        modifier = Modifier.testTag(retryButtonTag)
                    ) {
                        Text("重新查询")
                    }
                }
            }
            QualityDialogBodyState.CONTENT -> {
                val specialItems = availableQualities.filter { it.quality.isSpecial }
                val normalItems = availableQualities.filterNot { it.quality.isSpecial }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                        .testTag("song_quality_dialog_list"),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (specialItems.isNotEmpty()) {
                        QualityGroupHeader("特殊音质")
                        specialItems.forEach { item ->
                            SongQualityOptionRow(
                                item = item,
                                isSelected = selectedQuality == item.quality,
                                isCurrentPlaying = currentPlayingQuality == item.quality,
                                isDownloadedQuality = item.quality in downloadedQualities,
                                userVipTier = userVipTier,
                                optionTag = "$optionTagPrefix${item.quality.value}",
                                downloadedBadgeTag = "$downloadedBadgeTagPrefix${item.quality.value}",
                                currentBadgeTag = "$currentBadgeTagPrefix${item.quality.value}",
                                onClick = { onSelectQuality(item.quality) }
                            )
                        }
                    }
                    if (normalItems.isNotEmpty()) {
                        if (specialItems.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            QualityGroupHeader("普通音质")
                        }
                        normalItems.forEach { item ->
                            SongQualityOptionRow(
                                item = item,
                                isSelected = selectedQuality == item.quality,
                                isCurrentPlaying = currentPlayingQuality == item.quality,
                                isDownloadedQuality = item.quality in downloadedQualities,
                                userVipTier = userVipTier,
                                optionTag = "$optionTagPrefix${item.quality.value}",
                                downloadedBadgeTag = "$downloadedBadgeTagPrefix${item.quality.value}",
                                currentBadgeTag = "$currentBadgeTagPrefix${item.quality.value}",
                                onClick = { onSelectQuality(item.quality) }
                            )
                        }
                    }
                    if (selectedQuality == null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = emptyUnlockedMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QualityGroupHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

@Composable
private fun SongQualityOptionRow(
    item: AvailableSongQuality,
    isSelected: Boolean,
    isCurrentPlaying: Boolean,
    isDownloadedQuality: Boolean,
    userVipTier: VipTier,
    optionTag: String,
    downloadedBadgeTag: String,
    currentBadgeTag: String,
    onClick: () -> Unit
) {
    val quality = item.quality
    val isUnlocked = quality.requiredVipTier.level <= userVipTier.level
    val cloudSpecSummary = formatAvailableQualitySpec(item)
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
            .clickable(enabled = isUnlocked) { onClick() }
            .testTag(optionTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(
                selected = isSelected,
                onClick = if (isUnlocked) onClick else null,
                enabled = isUnlocked
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = quality.label,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (quality.requiredVipTier != VipTier.NONE) {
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
                    if (isCurrentPlaying) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag(currentBadgeTag)
                        ) {
                            Text(
                                text = "当前",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                    if (isDownloadedQuality) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.testTag(downloadedBadgeTag)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DownloadDone,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = "已下载",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                val detailLine = buildString {
                    if (!isUnlocked) {
                        append("需要${quality.requiredVipTier.label}解锁 · ")
                    }
                    if (cloudSpecSummary.isNotBlank()) {
                        append(cloudSpecSummary)
                        append(" · ")
                    }
                    append(quality.description)
                }
                Text(
                    text = detailLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

internal fun pickInitialDownloadQuality(
    available: List<AvailableSongQuality>,
    preferredDefault: QualityLevel,
    userVipTier: VipTier,
    specialFallbackTarget: QualityLevel = QualityLevel.DEFAULT_SPECIAL_FALLBACK
): QualityLevel? {
    val unlockedAvailable = available
        .map { it.quality }
        .filter { it.requiredVipTier.level <= userVipTier.level }
    if (unlockedAvailable.isEmpty()) return null

    val fallbackOrder = NcmApi.qualityFallbackOrder(preferredDefault, specialFallbackTarget)
    for (candidate in fallbackOrder) {
        if (candidate in unlockedAvailable) {
            return candidate
        }
    }
    return unlockedAvailable.minByOrNull { QualityLevel.displayOrderIndex(it) }
}

internal fun pickInitialPlaybackQuality(
    available: List<AvailableSongQuality>,
    currentPlayingQuality: QualityLevel?,
    preferredDefault: QualityLevel,
    userVipTier: VipTier,
    specialFallbackTarget: QualityLevel = QualityLevel.DEFAULT_SPECIAL_FALLBACK
): QualityLevel? {
    val unlockedAvailable = available
        .map { it.quality }
        .filter { it.requiredVipTier.level <= userVipTier.level }
    if (unlockedAvailable.isEmpty()) return null

    if (currentPlayingQuality != null && currentPlayingQuality in unlockedAvailable) {
        return currentPlayingQuality
    }
    return pickInitialDownloadQuality(
        available = available,
        preferredDefault = preferredDefault,
        userVipTier = userVipTier,
        specialFallbackTarget = specialFallbackTarget
    )
}

private fun formatAvailableQualitySpec(item: AvailableSongQuality): String {
    val parts = mutableListOf<String>()
    if (item.fileSizeBytes > 0L) {
        val mb = item.fileSizeBytes / (1024f * 1024f)
        parts.add(
            if (mb >= 1.0f) String.format(java.util.Locale.US, "%.1f MB", mb)
            else String.format(java.util.Locale.US, "%.0f KB", item.fileSizeBytes / 1024f)
        )
    }
    if (item.sampleRateHz > 0) {
        parts.add(String.format(java.util.Locale.US, "%.1f kHz", item.sampleRateHz / 1000f))
    }
    if (item.bitrateKbps > 0) {
        parts.add("${item.bitrateKbps} kbps")
    }
    return parts.joinToString(" · ")
}
