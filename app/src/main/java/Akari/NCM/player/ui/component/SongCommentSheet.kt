package Akari.NCM.player.ui.component

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.api.NcmWikiCommentApi
import Akari.NCM.player.core.comment.CommentHelpers
import Akari.NCM.player.core.comment.CommentSortType
import Akari.NCM.player.core.comment.SongCommentItem
import Akari.NCM.player.ui.theme.EdgeToEdgeDialogWindowEffect
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.ThumbUpOffAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

@Composable
fun SongCommentSheet(
    songId: Long,
    title: String,
    artist: String,
    ncmApi: NcmApi,
    onDismiss: () -> Unit,
    onSeekToMs: ((Long) -> Unit)? = null,
    onOpenWiki: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val isLoggedIn = ncmApi.sessionManager?.isLoggedIn() == true

    // Main comments state
    var sortType by remember(songId) { mutableStateOf(CommentSortType.RECOMMEND) }
    var comments by remember(songId) { mutableStateOf<List<SongCommentItem>>(emptyList()) }
    var totalCount by remember(songId) { mutableIntStateOf(0) }
    var pageNo by remember(songId) { mutableIntStateOf(1) }
    var nextCursor by remember(songId) { mutableStateOf<String?>(null) }
    var hasMore by remember(songId) { mutableStateOf(false) }
    var isLoading by remember(songId) { mutableStateOf(true) }
    var isLoadingMore by remember(songId) { mutableStateOf(false) }
    var errorMessage by remember(songId) { mutableStateOf<String?>(null) }
    var reloadNonce by remember(songId) { mutableIntStateOf(0) }

    // Floor reply sub-view state
    var activeFloorRoot by remember(songId) { mutableStateOf<SongCommentItem?>(null) }
    var floorComments by remember(songId) { mutableStateOf<List<SongCommentItem>>(emptyList()) }
    var floorTotalCount by remember(songId) { mutableIntStateOf(0) }
    var floorNextTime by remember(songId) { mutableLongStateOf(-1L) }
    var floorHasMore by remember(songId) { mutableStateOf(false) }
    var floorLoading by remember(songId) { mutableStateOf(false) }
    var floorLoadingMore by remember(songId) { mutableStateOf(false) }
    var floorError by remember(songId) { mutableStateOf<String?>(null) }

    // Composer & dialogs state
    var draftText by remember(songId) { mutableStateOf("") }
    var replyTarget by remember(songId) { mutableStateOf<SongCommentItem?>(null) }
    var isSubmitting by remember(songId) { mutableStateOf(false) }
    var pendingDeleteComment by remember(songId) { mutableStateOf<SongCommentItem?>(null) }
    var previewImageUrl by remember(songId) { mutableStateOf<String?>(null) }
    var likingIds by remember(songId) { mutableStateOf<Set<Long>>(emptySet()) }

    fun loadMainPage(reset: Boolean) {
        scope.launch {
            val targetPage = if (reset) 1 else pageNo + 1
            val cursorToUse = if (reset) null else nextCursor
            if (reset) {
                isLoading = true
                errorMessage = null
            } else {
                if (isLoadingMore || !hasMore) return@launch
                isLoadingMore = true
            }
            val res = NcmWikiCommentApi.getSongComments(
                ncmApi = ncmApi,
                songId = songId,
                sortType = sortType,
                pageNo = targetPage,
                pageSize = 20,
                previousCursor = cursorToUse
            )
            res.onSuccess { page ->
                comments = if (reset) {
                    page.comments
                } else {
                    val existingIds = comments.map { it.commentId }.toHashSet()
                    comments + page.comments.filter { it.commentId !in existingIds }
                }
                totalCount = page.totalCount
                pageNo = targetPage
                nextCursor = page.nextCursor
                hasMore = page.hasMore
                errorMessage = null
            }.onFailure { err ->
                if (reset) {
                    errorMessage = err.message ?: "获取评论失败"
                } else {
                    hasMore = false
                    Toast.makeText(context, err.message ?: "加载更多评论失败", Toast.LENGTH_SHORT).show()
                }
            }
            isLoading = false
            isLoadingMore = false
        }
    }

    fun loadFloorPage(root: SongCommentItem, reset: Boolean) {
        scope.launch {
            val reqTime = if (reset) -1L else floorNextTime
            if (reset) {
                floorLoading = true
                floorError = null
            } else {
                if (floorLoadingMore || !floorHasMore) return@launch
                floorLoadingMore = true
            }
            val res = NcmWikiCommentApi.getFloorComments(
                ncmApi = ncmApi,
                songId = songId,
                parentCommentId = root.commentId,
                time = reqTime,
                limit = 20
            )
            res.onSuccess { page ->
                if (reset && page.ownerComment != null) {
                    activeFloorRoot = page.ownerComment
                }
                floorComments = if (reset) {
                    page.comments
                } else {
                    val existing = floorComments.map { it.commentId }.toHashSet()
                    floorComments + page.comments.filter { it.commentId !in existing }
                }
                floorTotalCount = page.totalCount
                floorNextTime = page.nextTime
                floorHasMore = page.hasMore
                floorError = null
            }.onFailure { err ->
                if (reset) {
                    floorError = err.message ?: "加载楼层回复失败"
                } else {
                    floorHasMore = false
                }
            }
            floorLoading = false
            floorLoadingMore = false
        }
    }

    fun toggleLike(item: SongCommentItem) {
        if (!isLoggedIn) {
            Toast.makeText(context, "请先登录网易云账号", Toast.LENGTH_SHORT).show()
            return
        }
        if (item.commentId in likingIds) return
        val newLiked = !item.liked
        val delta = if (newLiked) 1 else -1

        fun applyLocal(targetId: Long, likedState: Boolean, countDelta: Int) {
            comments = comments.map { c ->
                if (c.commentId == targetId) c.copy(liked = likedState, likedCount = (c.likedCount + countDelta).coerceAtLeast(0)) else c
            }
            floorComments = floorComments.map { c ->
                if (c.commentId == targetId) c.copy(liked = likedState, likedCount = (c.likedCount + countDelta).coerceAtLeast(0)) else c
            }
            activeFloorRoot?.let { root ->
                if (root.commentId == targetId) {
                    activeFloorRoot = root.copy(liked = likedState, likedCount = (root.likedCount + countDelta).coerceAtLeast(0))
                }
            }
        }

        likingIds = likingIds + item.commentId
        applyLocal(item.commentId, newLiked, delta)
        scope.launch {
            val res = NcmWikiCommentApi.likeComment(ncmApi, songId, item.commentId, newLiked)
            res.onFailure { err ->
                // Rollback optimistic update on failure
                applyLocal(item.commentId, item.liked, -delta)
                Toast.makeText(context, err.message ?: "点赞操作失败", Toast.LENGTH_SHORT).show()
            }
            likingIds = likingIds - item.commentId
        }
    }

    fun submitComment() {
        val text = draftText.trim()
        if (text.isBlank() || isSubmitting) return
        if (!isLoggedIn) {
            Toast.makeText(context, "请先登录网易云账号", Toast.LENGTH_SHORT).show()
            return
        }
        val effectiveReplyTarget = replyTarget ?: activeFloorRoot
        isSubmitting = true
        scope.launch {
            val result = if (effectiveReplyTarget != null) {
                NcmWikiCommentApi.replyComment(ncmApi, songId, effectiveReplyTarget.commentId, text)
            } else {
                NcmWikiCommentApi.addComment(ncmApi, songId, text)
            }
            result.onSuccess { created ->
                draftText = ""
                replyTarget = null
                Toast.makeText(context, if (effectiveReplyTarget != null) "回复成功" else "评论已发表", Toast.LENGTH_SHORT).show()
                val floorRoot = activeFloorRoot
                if (floorRoot != null) {
                    if (created != null) {
                        floorComments = listOf(created) + floorComments
                        floorTotalCount += 1
                    } else {
                        loadFloorPage(floorRoot, reset = true)
                    }
                } else {
                    if (created != null) {
                        comments = listOf(created) + comments
                        totalCount += 1
                    } else {
                        loadMainPage(reset = true)
                    }
                }
            }.onFailure { err ->
                Toast.makeText(context, err.message ?: "发送失败", Toast.LENGTH_SHORT).show()
            }
            isSubmitting = false
        }
    }

    fun confirmDelete(item: SongCommentItem) {
        scope.launch {
            val res = NcmWikiCommentApi.deleteComment(ncmApi, songId, item.commentId)
            res.onSuccess {
                comments = comments.filterNot { it.commentId == item.commentId }
                floorComments = floorComments.filterNot { it.commentId == item.commentId }
                if (activeFloorRoot?.commentId == item.commentId) {
                    activeFloorRoot = null
                }
                totalCount = (totalCount - 1).coerceAtLeast(0)
                Toast.makeText(context, "评论已删除", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, err.message ?: "删除失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(songId, sortType, reloadNonce) {
        loadMainPage(reset = true)
    }

    val mainListState = rememberLazyListState()
    val shouldLoadMoreMain by remember {
        derivedStateOf {
            val info = mainListState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            hasMore && !isLoading && !isLoadingMore && info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 4
        }
    }
    LaunchedEffect(shouldLoadMoreMain) {
        if (shouldLoadMoreMain) loadMainPage(reset = false)
    }

    val floorListState = rememberLazyListState()
    val shouldLoadMoreFloor by remember {
        derivedStateOf {
            val info = floorListState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            floorHasMore && !floorLoading && !floorLoadingMore && info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 3
        }
    }
    LaunchedEffect(shouldLoadMoreFloor, activeFloorRoot) {
        val root = activeFloorRoot
        if (shouldLoadMoreFloor && root != null) loadFloorPage(root, reset = false)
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
                .heightIn(max = screenHeight * 0.90f)
                .navigationBarsPadding()
                .imePadding()
                .testTag("song_comment_sheet")
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (activeFloorRoot != null) {
                    IconButton(
                        onClick = {
                            activeFloorRoot = null
                            replyTarget = null
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回评论列表")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (floorTotalCount > 0) "回复 ($floorTotalCount)" else "楼层回复",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 4.dp)
                    ) {
                        Text(
                            text = if (totalCount > 0) "评论 ($totalCount)" else "评论",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "$title · ${artist.ifBlank { "未知歌手" }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (onOpenWiki != null) {
                        IconButton(
                            onClick = {
                                onDismiss()
                                onOpenWiki()
                            },
                            modifier = Modifier.testTag("comment_open_wiki_btn")
                        ) {
                            Icon(
                                Icons.Rounded.AutoStories,
                                contentDescription = "歌曲百科",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    IconButton(
                        onClick = { reloadNonce++ },
                        enabled = !isLoading
                    ) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = "刷新",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Sort selector when viewing top-level list
            if (activeFloorRoot == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CommentSortType.entries.forEach { option ->
                        FilterChip(
                            selected = sortType == option,
                            onClick = { if (sortType != option) sortType = option },
                            label = { Text(option.label, fontSize = 12.sp) },
                            modifier = Modifier.testTag("comment_sort_${option.name}")
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            // Main or Floor list
            Box(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .heightIn(min = 240.dp)
                    .fillMaxWidth()
            ) {
                val floorRoot = activeFloorRoot
                if (floorRoot != null) {
                    when {
                        floorLoading -> {
                            Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                        floorError != null && floorComments.isEmpty() -> {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(floorError!!, color = MaterialTheme.colorScheme.error)
                                FilledTonalButton(onClick = { loadFloorPage(floorRoot, reset = true) }) {
                                    Text("重试")
                                }
                            }
                        }
                        else -> {
                            LazyColumn(
                                state = floorListState,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                item(key = "floor_owner_${floorRoot.commentId}") {
                                    CommentCardItem(
                                        item = floorRoot,
                                        showFloorButton = false,
                                        onToggleLike = { toggleLike(floorRoot) },
                                        onReply = { replyTarget = floorRoot },
                                        onDelete = if (floorRoot.isOwner) ({ pendingDeleteComment = floorRoot }) else null,
                                        onOpenFloor = {},
                                        onSeekToMs = onSeekToMs,
                                        onPreviewImage = { previewImageUrl = it }
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                }
                                items(floorComments, key = { "floor_${it.commentId}" }) { reply ->
                                    CommentCardItem(
                                        item = reply,
                                        showFloorButton = false,
                                        onToggleLike = { toggleLike(reply) },
                                        onReply = { replyTarget = reply },
                                        onDelete = if (reply.isOwner) ({ pendingDeleteComment = reply }) else null,
                                        onOpenFloor = {},
                                        onSeekToMs = onSeekToMs,
                                        onPreviewImage = { previewImageUrl = it }
                                    )
                                }
                                if (floorLoadingMore) {
                                    item {
                                        Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    when {
                        isLoading -> {
                            Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                        errorMessage != null && comments.isEmpty() -> {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(errorMessage!!, color = MaterialTheme.colorScheme.error)
                                FilledTonalButton(onClick = { reloadNonce++ }) {
                                    Text("重试")
                                }
                            }
                        }
                        comments.isEmpty() -> {
                            Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = "暂无评论",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        else -> {
                            LazyColumn(
                                state = mainListState,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(comments, key = { "c_${it.commentId}" }) { item ->
                                    CommentCardItem(
                                        item = item,
                                        showFloorButton = item.replyCount > 0,
                                        onToggleLike = { toggleLike(item) },
                                        onReply = { replyTarget = item },
                                        onDelete = if (item.isOwner) ({ pendingDeleteComment = item }) else null,
                                        onOpenFloor = {
                                            activeFloorRoot = item
                                            floorComments = emptyList()
                                            floorTotalCount = item.replyCount
                                            floorNextTime = -1L
                                            floorHasMore = false
                                            loadFloorPage(item, reset = true)
                                        },
                                        onSeekToMs = onSeekToMs,
                                        onPreviewImage = { previewImageUrl = it }
                                    )
                                }
                                if (isLoadingMore) {
                                    item {
                                        Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            // Bottom composer bar (Add / Reply)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                val activeReply = replyTarget
                if (activeReply != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "回复 @${activeReply.user.nickname}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { replyTarget = null },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "取消回复", modifier = Modifier.size(16.dp))
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = draftText,
                        onValueChange = { if (it.length <= CommentHelpers.MAX_COMMENT_LENGTH) draftText = it },
                        placeholder = {
                            Text(
                                text = when {
                                    !isLoggedIn -> "登录后发表评论"
                                    activeReply != null -> "回复 @${activeReply.user.nickname}"
                                    activeFloorRoot != null -> "回复楼层..."
                                    else -> "写评论..."
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        enabled = isLoggedIn && !isSubmitting,
                        singleLine = false,
                        maxLines = 3,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("comment_input_field")
                    )
                    IconButton(
                        onClick = { submitComment() },
                        enabled = isLoggedIn && draftText.isNotBlank() && !isSubmitting,
                        modifier = Modifier.testTag("comment_send_btn")
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                Icons.AutoMirrored.Rounded.Send,
                                contentDescription = "发送",
                                tint = if (isLoggedIn && draftText.isNotBlank()) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    pendingDeleteComment?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteComment = null },
            title = { Text("删除评论") },
            text = { Text("确认删除这条评论吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteComment = null
                        confirmDelete(target)
                    }
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteComment = null }) {
                    Text("取消")
                }
            }
        )
    }

    previewImageUrl?.let { imgUrl ->
        Dialog(onDismissRequest = { previewImageUrl = null }) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color.Black,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { previewImageUrl = null }
            ) {
                AsyncImage(
                    model = imgUrl,
                    contentDescription = "评论图片",
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp),
                    contentScale = ContentScale.Fit
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CommentCardItem(
    item: SongCommentItem,
    showFloorButton: Boolean,
    onToggleLike: () -> Unit,
    onReply: () -> Unit,
    onDelete: (() -> Unit)?,
    onOpenFloor: () -> Unit,
    onSeekToMs: ((Long) -> Unit)?,
    onPreviewImage: (String) -> Unit
) {
    val context = LocalContext.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onReply,
                onLongClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("comment", item.content))
                    Toast.makeText(context, "已复制评论", Toast.LENGTH_SHORT).show()
                }
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    if (!item.user.avatarUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = item.user.avatarUrl,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(
                            Icons.Rounded.Person,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.user.nickname,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val meta = listOfNotNull(
                        item.timeStr.takeIf { it.isNotBlank() },
                        item.ipLocation?.takeIf { it.isNotBlank() }
                    ).joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (onDelete != null) {
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "删除",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = onReply,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.Reply,
                            contentDescription = "回复",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onToggleLike)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (item.likedCount > 0) {
                            Text(
                                text = CommentHelpers.formatCompactCount(item.likedCount),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (item.liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = if (item.liked) Icons.Rounded.ThumbUp else Icons.Rounded.ThumbUpOffAlt,
                            contentDescription = if (item.liked) "取消点赞" else "点赞",
                            tint = if (item.liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }

            if (item.content.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                CommentBodyWithTimestamps(
                    content = item.content,
                    onSeekToMs = onSeekToMs
                )
            }

            if (item.beReplied.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                item.beReplied.take(2).forEach { ref ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (ref.nickname.isNotBlank()) "@${ref.nickname}: ${ref.content}" else ref.content,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            if (item.imageUrls.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(item.imageUrls) { imgUrl ->
                        AsyncImage(
                            model = imgUrl,
                            contentDescription = "评论图片",
                            modifier = Modifier
                                .size(76.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onPreviewImage(imgUrl) },
                            contentScale = ContentScale.Crop
                        )
                    }
                }
            }

            if (showFloorButton && item.replyCount > 0) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "查看 ${item.replyCount} 条回复 ›",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onOpenFloor)
                        .padding(vertical = 2.dp, horizontal = 4.dp)
                )
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun CommentBodyWithTimestamps(
    content: String,
    onSeekToMs: ((Long) -> Unit)?
) {
    val matches = remember(content) { CommentHelpers.extractTimestamps(content) }
    val bodyStyle = MaterialTheme.typography.bodyMedium.copy(
        color = MaterialTheme.colorScheme.onSurface,
        lineHeight = 20.sp
    )
    if (matches.isEmpty() || onSeekToMs == null) {
        Text(text = content, style = bodyStyle)
        return
    }
    val linkColor = MaterialTheme.colorScheme.primary
    val annotated = remember(content, matches, linkColor) {
        buildAnnotatedString {
            append(content)
            matches.forEach { m ->
                addStyle(
                    style = SpanStyle(
                        color = linkColor,
                        fontWeight = FontWeight.SemiBold,
                        textDecoration = TextDecoration.Underline
                    ),
                    start = m.startIndex,
                    end = m.endIndex
                )
                addStringAnnotation(
                    tag = "SEEK_MS",
                    annotation = m.positionMs.toString(),
                    start = m.startIndex,
                    end = m.endIndex
                )
            }
        }
    }
    ClickableText(
        text = annotated,
        style = bodyStyle,
        onClick = { offset ->
            annotated.getStringAnnotations("SEEK_MS", offset, offset)
                .firstOrNull()
                ?.item
                ?.toLongOrNull()
                ?.let { onSeekToMs(it) }
        }
    )
}
