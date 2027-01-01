package Akari.NCM.player.ui.component

import Akari.NCM.player.core.together.ListenTogetherCallbacks
import Akari.NCM.player.core.together.ListenTogetherPhase
import Akari.NCM.player.core.together.ListenTogetherRoomKind
import Akari.NCM.player.core.together.ListenTogetherUiState
import Akari.NCM.player.core.together.MultiQueueTrack
import Akari.NCM.player.core.together.MultiRoomVisibility
import Akari.NCM.player.core.together.PendingListenInvite
import Akari.NCM.player.ui.theme.PlayerExpressivePalette
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

private val LiveGreenColor = Color(0xFF72E8A8)
private val LiveGreenBgColor = Color(0x3372E8A8)
private val DangerTextColor = Color(0xFFFFB3BC)
private val DangerBgColor = Color(0x33FF6978)

private data class ListenTogetherBadgeSpec(
    val text: String,
    val containerColor: Color,
    val contentColor: Color,
    val showPulseDot: Boolean = false
)

/**
 * 快捷功能抽屉内的「一起听」卡片（极简原生风格 + 全状态平滑过渡动画）。
 * - 未进房默认收起态：仅保留图标、标题与箭头，无多余描述或徽章，与上下快捷卡片视觉密度完全一致；
 * - 有邀请或同听中：平滑展示 6dp 状态徽章与极简副标题；
 * - 点击展开：在抽屉内联展开紧凑操作面板，所有状态与模式切换均附带弹性过渡动效。
 */
@Composable
fun ListenTogetherQuickCard(
    state: ListenTogetherUiState,
    callbacks: ListenTogetherCallbacks,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    palette: PlayerExpressivePalette,
    surfaceColor: Color,
    cardText: Color,
    cardSubText: Color,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    // 临时状态提示自动消退
    LaunchedEffect(state.statusMessage) {
        if (!state.statusMessage.isNullOrBlank()) {
            delay(3_000L)
            callbacks.onClearStatusMessage()
        }
    }

    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "ListenTogetherChevronRotation"
    )

    val borderColor by animateColorAsState(
        targetValue = if (state.isActivelySyncing) {
            palette.playedLyricColor.copy(alpha = 0.36f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
        label = "ListenTogetherCardBorder"
    )

    val badgeSpec: ListenTogetherBadgeSpec? = remember(
        state.isLoggedIn,
        state.phase,
        state.pendingInvite,
        state.onlineCount,
        palette
    ) {
        when {
            !state.isLoggedIn -> ListenTogetherBadgeSpec(
                text = "需登录",
                containerColor = palette.secondaryButtonContainer,
                contentColor = palette.onSecondaryButton
            )
            state.phase == ListenTogetherPhase.DUO_ACTIVE -> ListenTogetherBadgeSpec(
                text = "双人同步",
                containerColor = LiveGreenBgColor,
                contentColor = LiveGreenColor,
                showPulseDot = true
            )
            state.phase == ListenTogetherPhase.DUO_WAITING -> ListenTogetherBadgeSpec(
                text = "等待加入",
                containerColor = palette.secondaryButtonContainer,
                contentColor = palette.onSecondaryButton
            )
            state.phase == ListenTogetherPhase.MULTI_MATCHING -> ListenTogetherBadgeSpec(
                text = "匹配中",
                containerColor = palette.primaryButtonContainer,
                contentColor = palette.onPrimaryButton
            )
            state.phase == ListenTogetherPhase.MULTI_ACTIVE -> ListenTogetherBadgeSpec(
                text = "${state.onlineCount.coerceAtLeast(1)}人",
                containerColor = LiveGreenBgColor,
                contentColor = LiveGreenColor,
                showPulseDot = true
            )
            state.phase == ListenTogetherPhase.ENDED_BY_PEER -> ListenTogetherBadgeSpec(
                text = "已结束",
                containerColor = DangerBgColor,
                contentColor = DangerTextColor
            )
            state.pendingInvite != null -> ListenTogetherBadgeSpec(
                text = "1 条邀请",
                containerColor = palette.primaryButtonContainer,
                contentColor = palette.onPrimaryButton
            )
            else -> null
        }
    }

    val subtitleText: String? = remember(
        state.isLoggedIn,
        state.phase,
        state.pendingInvite,
        state.partner,
        state.roomId,
        state.multiVisibility
    ) {
        if (!state.isLoggedIn) return@remember null
        when (state.phase) {
            ListenTogetherPhase.DUO_ACTIVE -> {
                val name = state.partner?.nickname?.takeIf { it.isNotBlank() } ?: "好友"
                "与 $name 同听中"
            }
            ListenTogetherPhase.DUO_WAITING -> state.roomId?.let { "房间 $it" }
            ListenTogetherPhase.MULTI_ACTIVE -> state.multiVisibility.label
            ListenTogetherPhase.IDLE -> state.pendingInvite?.let { "来自 ${it.inviterName}" }
            else -> null
        }
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = surfaceColor,
        border = if (borderColor.alpha > 0.01f) BorderStroke(1.dp, borderColor) else null,
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable(onClick = onToggleExpand)
                    .padding(14.dp)
                    .testTag("quick_card_listen_together"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Headphones,
                    contentDescription = null,
                    tint = palette.playedLyricColor,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "一起听",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = cardText
                        )
                        AnimatedVisibility(
                            visible = badgeSpec != null,
                            enter = fadeIn(tween(200)) +
                                expandHorizontally(tween(200)) +
                                scaleIn(initialScale = 0.85f, animationSpec = tween(200)),
                            exit = fadeOut(tween(140)) +
                                shrinkHorizontally(tween(160)) +
                                scaleOut(targetScale = 0.85f, animationSpec = tween(140))
                        ) {
                            badgeSpec?.let { spec ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Spacer(Modifier.width(6.dp))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = spec.containerColor,
                                        modifier = Modifier.testTag("listen_together_badge")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                        ) {
                                            if (spec.showPulseDot) {
                                                LivePulseDot(size = 6.dp, color = spec.contentColor)
                                                Spacer(Modifier.width(4.dp))
                                            }
                                            Text(
                                                text = spec.text,
                                                fontSize = 10.sp,
                                                color = spec.contentColor,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    AnimatedVisibility(
                        visible = !subtitleText.isNullOrBlank(),
                        enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                        exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
                    ) {
                        Text(
                            text = subtitleText.orEmpty(),
                            fontSize = 12.sp,
                            color = cardSubText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("listen_together_subtitle")
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                if (state.isBusy) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = palette.playedLyricColor,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "收起一起听" else "展开一起听",
                        tint = cardSubText,
                        modifier = Modifier
                            .size(22.dp)
                            .graphicsLayer { rotationZ = chevronRotation }
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) + fadeIn(tween(220)),
                exit = shrinkVertically(tween(200)) + fadeOut(tween(150))
            ) {
                ListenTogetherSubMenuContent(
                    state = state,
                    callbacks = callbacks,
                    palette = palette,
                    cardText = cardText,
                    cardSubText = cardSubText,
                    onCopyShareLink = {
                        val url = state.buildShareUrl()
                        if (!url.isNullOrBlank()) {
                            copyShareText(context, url)
                        } else {
                            Toast.makeText(context, "暂无可复制的房间链接", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun ListenTogetherSubMenuContent(
    state: ListenTogetherUiState,
    callbacks: ListenTogetherCallbacks,
    palette: PlayerExpressivePalette,
    cardText: Color,
    cardSubText: Color,
    onCopyShareLink: () -> Unit
) {
    val subCardBg = palette.secondaryButtonContainer.copy(alpha = 0.45f)
    val contentKey = if (!state.isLoggedIn) "NOT_LOGGED_IN" else state.phase.name

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
            .testTag("quick_submenu_listen_together")
    ) {
        HorizontalDivider(color = cardSubText.copy(alpha = 0.2f))

        AnimatedVisibility(
            visible = !state.statusMessage.isNullOrBlank(),
            enter = expandVertically(tween(180)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(160)) + fadeOut(tween(140))
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = palette.primaryButtonContainer.copy(alpha = 0.18f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = state.statusMessage.orEmpty(),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = cardText,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                )
            }
        }

        AnimatedContent(
            targetState = contentKey,
            transitionSpec = {
                (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                    scaleIn(initialScale = 0.97f, animationSpec = tween(220)))
                    .togetherWith(
                        fadeOut(tween(140)) +
                            scaleOut(targetScale = 0.97f, animationSpec = tween(140))
                    ) using SizeTransform(clip = false)
            },
            label = "ListenTogetherPhaseTransition"
        ) { key ->
            when (key) {
                "NOT_LOGGED_IN" -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = subCardBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "登录网易云后使用",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = cardText
                            )
                            Text(
                                text = "请前往「我的」登录",
                                fontSize = 12.sp,
                                color = cardSubText
                            )
                        }
                    }
                }

                ListenTogetherPhase.IDLE.name -> {
                    IdleListenTogetherPanel(
                        pendingInvite = state.pendingInvite,
                        isBusy = state.isBusy,
                        callbacks = callbacks,
                        palette = palette,
                        subCardBg = subCardBg,
                        cardText = cardText,
                        cardSubText = cardSubText
                    )
                }

                ListenTogetherPhase.DUO_WAITING.name -> {
                    DuoWaitingPanel(
                        state = state,
                        callbacks = callbacks,
                        palette = palette,
                        subCardBg = subCardBg,
                        cardText = cardText,
                        cardSubText = cardSubText,
                        onCopyShareLink = onCopyShareLink
                    )
                }

                ListenTogetherPhase.DUO_ACTIVE.name -> {
                    DuoActivePanel(
                        state = state,
                        callbacks = callbacks,
                        palette = palette,
                        subCardBg = subCardBg,
                        cardText = cardText,
                        cardSubText = cardSubText
                    )
                }

                ListenTogetherPhase.MULTI_MATCHING.name -> {
                    MultiMatchingPanel(
                        callbacks = callbacks,
                        palette = palette,
                        subCardBg = subCardBg,
                        cardText = cardText
                    )
                }

                ListenTogetherPhase.MULTI_ACTIVE.name -> {
                    MultiActivePanel(
                        state = state,
                        callbacks = callbacks,
                        palette = palette,
                        subCardBg = subCardBg,
                        cardText = cardText,
                        cardSubText = cardSubText,
                        onCopyShareLink = onCopyShareLink
                    )
                }

                ListenTogetherPhase.ENDED_BY_PEER.name -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = subCardBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = state.endedReason ?: "对方已关闭房间",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = cardText,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            CompactPrimaryButton(
                                text = "确定",
                                palette = palette,
                                onClick = callbacks.onAcknowledgeEnded
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IdleListenTogetherPanel(
    pendingInvite: PendingListenInvite?,
    isBusy: Boolean,
    callbacks: ListenTogetherCallbacks,
    palette: PlayerExpressivePalette,
    subCardBg: Color,
    cardText: Color,
    cardSubText: Color
) {
    var selectedKind by rememberSaveable { mutableStateOf(ListenTogetherRoomKind.DUO) }
    var multiVisibility by rememberSaveable { mutableStateOf(MultiRoomVisibility.PUBLIC) }
    var linkInput by rememberSaveable { mutableStateOf("") }

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        // 置顶私信邀请卡片（平滑进出场）
        AnimatedVisibility(
            visible = pendingInvite != null,
            enter = expandVertically(tween(220)) + fadeIn(tween(200)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
        ) {
            pendingInvite?.let { invite ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.secondaryButtonContainer.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, palette.playedLyricColor.copy(alpha = 0.25f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("listen_together_invite_banner")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MemberAvatarCircle(
                            name = invite.inviterName,
                            avatarUrl = invite.inviterAvatarUrl,
                            size = 34.dp,
                            palette = palette
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${invite.inviterName} 邀请一起听",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = cardText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (invite.kind == ListenTogetherRoomKind.DUO) "双人" else "多人",
                                fontSize = 11.sp,
                                color = cardSubText
                            )
                        }
                        CompactPrimaryButton(
                            text = "接受",
                            palette = palette,
                            enabled = !isBusy,
                            onClick = { callbacks.onAcceptInvite(invite) }
                        )
                        CompactTonalButton(
                            text = "忽略",
                            palette = palette,
                            enabled = !isBusy,
                            onClick = callbacks.onDismissInvite
                        )
                    }
                }
            }
        }

        // 双人 / 多人 非重叠胶囊切换
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color.Black.copy(alpha = 0.20f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ModePillTab(
                    label = "双人",
                    selected = selectedKind == ListenTogetherRoomKind.DUO,
                    palette = palette,
                    unselectedText = cardSubText,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("lt_tab_duo"),
                    onClick = { selectedKind = ListenTogetherRoomKind.DUO }
                )
                ModePillTab(
                    label = "多人",
                    selected = selectedKind == ListenTogetherRoomKind.MULTI,
                    palette = palette,
                    unselectedText = cardSubText,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("lt_tab_multi"),
                    onClick = { selectedKind = ListenTogetherRoomKind.MULTI }
                )
            }
        }

        // 胶囊下方的紧凑操作卡片（带平滑交叉过渡）
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = subCardBg,
            modifier = Modifier.fillMaxWidth()
        ) {
            AnimatedContent(
                targetState = selectedKind,
                transitionSpec = {
                    val forward = targetState == ListenTogetherRoomKind.MULTI
                    val enterSlide = slideInHorizontally(tween(220)) { if (forward) it / 8 else -it / 8 }
                    val exitSlide = slideOutHorizontally(tween(160)) { if (forward) -it / 8 else it / 8 }
                    (enterSlide + fadeIn(tween(200)))
                        .togetherWith(exitSlide + fadeOut(tween(140)))
                        .using(SizeTransform(clip = false))
                },
                label = "ListenTogetherIdleTabContent"
            ) { kind ->
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp)
                ) {
                    if (kind == ListenTogetherRoomKind.DUO) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CompactPrimaryButton(
                                text = "创建房间",
                                palette = palette,
                                enabled = !isBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("lt_btn_create_duo"),
                                onClick = callbacks.onCreateDuoRoom
                            )
                            CompactTonalButton(
                                text = "查邀请",
                                palette = palette,
                                enabled = !isBusy,
                                modifier = Modifier.testTag("lt_btn_refresh_invites"),
                                onClick = callbacks.onRefreshInvites
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MultiRoomVisibility.entries.forEach { vis ->
                                FilterChip(
                                    selected = multiVisibility == vis,
                                    onClick = { multiVisibility = vis },
                                    label = { Text(vis.label, fontSize = 12.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = palette.primaryButtonContainer,
                                        selectedLabelColor = palette.onPrimaryButton,
                                        labelColor = cardText
                                    )
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CompactPrimaryButton(
                                text = "当前曲建房",
                                palette = palette,
                                enabled = !isBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("lt_btn_create_multi"),
                                onClick = { callbacks.onCreateMultiRoom(multiVisibility) }
                            )
                            CompactTonalButton(
                                text = "随机匹配",
                                palette = palette,
                                enabled = !isBusy,
                                modifier = Modifier.testTag("lt_btn_match_multi"),
                                onClick = callbacks.onStartMultiMatch
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(Color.Black.copy(alpha = 0.22f))
                                .border(
                                    width = 1.dp,
                                    color = cardSubText.copy(alpha = 0.22f),
                                    shape = RoundedCornerShape(11.dp)
                                )
                                .padding(horizontal = 11.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (linkInput.isEmpty()) {
                                Text(
                                    text = if (kind == ListenTogetherRoomKind.DUO) {
                                        "粘贴邀请链接或房间号"
                                    } else {
                                        "粘贴多人分享链接"
                                    },
                                    fontSize = 12.sp,
                                    color = cardSubText.copy(alpha = 0.7f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = linkInput,
                                onValueChange = { linkInput = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = cardText,
                                    fontSize = 12.5.sp
                                ),
                                cursorBrush = SolidColor(palette.playedLyricColor),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("lt_input_room_link")
                            )
                        }
                        CompactTonalButton(
                            text = "加入",
                            palette = palette,
                            enabled = !isBusy && linkInput.isNotBlank(),
                            modifier = Modifier.testTag("lt_btn_join_link"),
                            onClick = { callbacks.onJoinByInput(linkInput, kind) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DuoWaitingPanel(
    state: ListenTogetherUiState,
    callbacks: ListenTogetherCallbacks,
    palette: PlayerExpressivePalette,
    subCardBg: Color,
    cardText: Color,
    cardSubText: Color,
    onCopyShareLink: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = subCardBg,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                DuoPersonColumn(
                    name = state.selfNickname.ifBlank { "我" },
                    avatarUrl = state.selfAvatarUrl,
                    palette = palette,
                    textColor = cardText,
                    activeRing = true
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = palette.secondaryButtonContainer
                    ) {
                        Text(
                            text = state.roomId.orEmpty(),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.onSecondaryButton,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    Text("等待加入", fontSize = 11.sp, color = cardSubText)
                }
                DuoPersonColumn(
                    name = "好友",
                    avatarUrl = null,
                    palette = palette,
                    textColor = cardSubText,
                    activeRing = false
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CompactPrimaryButton(
                    text = "复制链接",
                    palette = palette,
                    modifier = Modifier.weight(1f),
                    onClick = onCopyShareLink
                )
                CompactDangerButton(
                    text = "取消",
                    onClick = callbacks.onEndRoom
                )
            }
        }
    }
}

@Composable
private fun DuoActivePanel(
    state: ListenTogetherUiState,
    callbacks: ListenTogetherCallbacks,
    palette: PlayerExpressivePalette,
    subCardBg: Color,
    cardText: Color,
    cardSubText: Color
) {
    var elapsedMinutes by remember(state.joinedAtElapsedMs) { mutableStateOf(0L) }
    LaunchedEffect(state.joinedAtElapsedMs) {
        if (state.joinedAtElapsedMs <= 0L) return@LaunchedEffect
        while (true) {
            elapsedMinutes = ((SystemClock.elapsedRealtime() - state.joinedAtElapsedMs) / 60_000L).coerceAtLeast(0L)
            delay(30_000L)
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = subCardBg,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    DuoPersonColumn(
                        name = state.selfNickname.ifBlank { "我" },
                        avatarUrl = state.selfAvatarUrl,
                        palette = palette,
                        textColor = cardText,
                        activeRing = true
                    )
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AnimatedWaveBars(color = palette.playedLyricColor)
                        Text(
                            text = if (elapsedMinutes > 0L) "$elapsedMinutes 分钟" else "同步中",
                            fontSize = 11.sp,
                            color = cardSubText
                        )
                    }
                    DuoPersonColumn(
                        name = state.partner?.nickname?.ifBlank { "好友" } ?: "好友",
                        avatarUrl = state.partner?.avatarUrl,
                        palette = palette,
                        textColor = cardText,
                        activeRing = true
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CompactTonalButton(
                        text = "校准进度",
                        palette = palette,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("lt_btn_force_sync"),
                        onClick = callbacks.onForceSyncNow
                    )
                    CompactTonalButton(
                        text = "同步队列",
                        palette = palette,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("lt_btn_push_queue"),
                        onClick = callbacks.onPushMyQueueToDuo
                    )
                }
            }
        }

        CompactDangerButton(
            text = "结束一起听",
            modifier = Modifier
                .fillMaxWidth()
                .testTag("lt_btn_end_room"),
            onClick = callbacks.onEndRoom
        )
    }
}

@Composable
private fun MultiMatchingPanel(
    callbacks: ListenTogetherCallbacks,
    palette: PlayerExpressivePalette,
    subCardBg: Color,
    cardText: Color
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = subCardBg,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AnimatedWaveBars(color = palette.playedLyricColor, barCount = 3)
            Text(
                text = "正在匹配听友...",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = cardText,
                modifier = Modifier.weight(1f)
            )
            CompactTonalButton(
                text = "取消",
                palette = palette,
                onClick = callbacks.onCancelMultiMatch
            )
        }
    }
}

@Composable
private fun MultiActivePanel(
    state: ListenTogetherUiState,
    callbacks: ListenTogetherCallbacks,
    palette: PlayerExpressivePalette,
    subCardBg: Color,
    cardText: Color,
    cardSubText: Color,
    onCopyShareLink: () -> Unit
) {
    var queueExpanded by rememberSaveable { mutableStateOf(false) }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = subCardBg,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MemberAvatarStack(
                        members = state.members,
                        selfName = state.selfNickname,
                        selfAvatar = state.selfAvatarUrl,
                        totalOnline = state.onlineCount,
                        palette = palette
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.multiVisibility.label,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = cardText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!state.currentRecommenderName.isNullOrBlank()) {
                            Text(
                                text = "${state.currentRecommenderName} 推荐",
                                fontSize = 11.sp,
                                color = cardSubText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    CompactTonalButton(
                        text = "邀请",
                        palette = palette,
                        onClick = onCopyShareLink
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val pushText = if (state.pushCooldownSec > 0) "${state.pushCooldownSec}s" else "推歌"
                    CompactPrimaryButton(
                        text = pushText,
                        palette = palette,
                        enabled = state.pushCooldownSec == 0,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("lt_btn_multi_push"),
                        onClick = callbacks.onPushCurrentSongMulti
                    )
                    val applaudLabel = if (state.currentApplaudCount > 0) "赞 ${state.currentApplaudCount}" else "赞"
                    CompactTonalButton(
                        text = applaudLabel,
                        palette = palette,
                        modifier = Modifier.testTag("lt_btn_multi_applaud"),
                        onClick = callbacks.onApplaudCurrentMulti
                    )
                    CompactTonalButton(
                        text = "切歌",
                        palette = palette,
                        modifier = Modifier.testTag("lt_btn_multi_skip"),
                        onClick = callbacks.onSkipCurrentMulti
                    )
                    CompactTonalButton(
                        text = "待播 ${state.multiWaitQueue.size}",
                        palette = palette,
                        modifier = Modifier.testTag("lt_btn_multi_queue"),
                        onClick = {
                            queueExpanded = !queueExpanded
                            if (queueExpanded) callbacks.onRefreshMultiQueue()
                        }
                    )
                }

                AnimatedVisibility(
                    visible = queueExpanded,
                    enter = expandVertically(
                        spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
                    ) + fadeIn(tween(200)),
                    exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lt_multi_wait_queue_list")
                    ) {
                        HorizontalDivider(color = cardSubText.copy(alpha = 0.18f))
                        if (state.multiWaitQueue.isEmpty()) {
                            Text(
                                text = "暂无待播推荐",
                                fontSize = 12.sp,
                                color = cardSubText,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        } else {
                            state.multiWaitQueue.take(6).forEachIndexed { idx, track ->
                                MultiQueueRowItem(
                                    index = idx + 1,
                                    track = track,
                                    palette = palette,
                                    cardText = cardText,
                                    cardSubText = cardSubText,
                                    onPromote = { callbacks.onPromoteMultiTrack(track) },
                                    onRemove = { callbacks.onRemoveMultiTrack(track) }
                                )
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CompactTonalButton(
                text = "换一间",
                palette = palette,
                modifier = Modifier.weight(1f),
                onClick = callbacks.onChangeMultiRoom
            )
            CompactDangerButton(
                text = "退出房间",
                modifier = Modifier
                    .weight(1f)
                    .testTag("lt_btn_end_room"),
                onClick = callbacks.onEndRoom
            )
        }
    }
}

@Composable
private fun MultiQueueRowItem(
    index: Int,
    track: MultiQueueTrack,
    palette: PlayerExpressivePalette,
    cardText: Color,
    cardSubText: Color,
    onPromote: () -> Unit,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = 0.18f))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = String.format("%02d", index),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = palette.playedLyricColor
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = cardText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (track.recommenderName.isNotBlank()) {
                Text(
                    text = track.recommenderName,
                    fontSize = 11.sp,
                    color = cardSubText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (track.isMine) {
            Surface(
                onClick = onRemove,
                shape = RoundedCornerShape(8.dp),
                color = DangerBgColor
            ) {
                Text(
                    text = "撤回",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = DangerTextColor,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        } else {
            Surface(
                onClick = onPromote,
                shape = RoundedCornerShape(8.dp),
                color = palette.secondaryButtonContainer
            ) {
                Text(
                    text = "顶歌",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.onSecondaryButton,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

/**
 * 播放页顶部轻量「一起听」联动胶囊（仅在有邀请、匹配中或同听时以平滑缩放+位移浮现）。
 */
@Composable
fun PlayerListenTogetherPill(
    state: ListenTogetherUiState,
    palette: PlayerExpressivePalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val visible = state.isInRoom || state.hasPendingInvite || state.phase == ListenTogetherPhase.MULTI_MATCHING

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(240)) +
            scaleIn(
                initialScale = 0.88f,
                animationSpec = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow)
            ) +
            slideInVertically(tween(240)) { -it / 3 },
        exit = fadeOut(tween(160)) +
            scaleOut(targetScale = 0.9f, animationSpec = tween(160)),
        modifier = modifier
    ) {
        val label = when (state.phase) {
            ListenTogetherPhase.DUO_ACTIVE -> "与 ${state.partner?.nickname?.ifBlank { "好友" } ?: "好友"} 一起听"
            ListenTogetherPhase.DUO_WAITING -> "等待好友加入"
            ListenTogetherPhase.MULTI_MATCHING -> "正在匹配..."
            ListenTogetherPhase.MULTI_ACTIVE -> "派对 · ${state.onlineCount.coerceAtLeast(1)}人"
            else -> state.pendingInvite?.let { "${it.inviterName} 邀请一起听" } ?: "一起听"
        }
        val showPulse = state.isActivelySyncing || state.phase == ListenTogetherPhase.MULTI_MATCHING

        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = palette.cardSurfaceColor.copy(alpha = 0.86f),
            border = BorderStroke(1.dp, palette.primaryTextColor.copy(alpha = 0.12f)),
            modifier = Modifier.testTag("player_top_listen_together_pill")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.padding(start = 10.dp, end = 12.dp, top = 7.dp, bottom = 7.dp)
            ) {
                if (showPulse) {
                    LivePulseDot(size = 7.dp, color = LiveGreenColor)
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Headphones,
                        contentDescription = null,
                        tint = palette.playedLyricColor,
                        modifier = Modifier.size(14.dp)
                    )
                }
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.primaryTextColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ModePillTab(
    label: String,
    selected: Boolean,
    palette: PlayerExpressivePalette,
    unselectedText: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(
        targetValue = if (selected) palette.primaryButtonContainer else Color.Transparent,
        animationSpec = tween(200),
        label = "ModePillBg"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) palette.onPrimaryButton else unselectedText,
        animationSpec = tween(200),
        label = "ModePillFg"
    )
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = bg,
        modifier = modifier.height(34.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                color = fg
            )
        }
    }
}

@Composable
private fun CompactPrimaryButton(
    text: String,
    palette: PlayerExpressivePalette,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = palette.primaryButtonContainer,
            contentColor = palette.onPrimaryButton,
            disabledContainerColor = palette.primaryButtonContainer.copy(alpha = 0.4f),
            disabledContentColor = palette.onPrimaryButton.copy(alpha = 0.6f)
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier = modifier.height(36.dp)
    ) {
        Text(text = text, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun CompactTonalButton(
    text: String,
    palette: PlayerExpressivePalette,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = palette.secondaryButtonContainer,
            contentColor = palette.onSecondaryButton
        ),
        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 0.dp),
        modifier = modifier.height(36.dp)
    ) {
        Text(text = text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun CompactDangerButton(
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = DangerBgColor,
            contentColor = DangerTextColor
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier = modifier.height(36.dp)
    ) {
        Text(text = text, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun DuoPersonColumn(
    name: String,
    avatarUrl: String?,
    palette: PlayerExpressivePalette,
    textColor: Color,
    activeRing: Boolean
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.width(76.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .then(
                    if (activeRing) {
                        Modifier.background(
                            Brush.linearGradient(listOf(palette.playedLyricColor, LiveGreenColor))
                        )
                    } else {
                        Modifier.border(
                            1.5.dp,
                            textColor.copy(alpha = 0.35f),
                            CircleShape
                        )
                    }
                )
                .padding(2.dp),
            contentAlignment = Alignment.Center
        ) {
            MemberAvatarCircle(
                name = name,
                avatarUrl = avatarUrl,
                size = 38.dp,
                palette = palette
            )
        }
        Text(
            text = name,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MemberAvatarStack(
    members: List<Akari.NCM.player.core.together.RoomMemberBrief>,
    selfName: String,
    selfAvatar: String?,
    totalOnline: Int,
    palette: PlayerExpressivePalette
) {
    val shown = members.take(3)
    Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
        if (shown.isEmpty()) {
            MemberAvatarCircle(name = selfName.ifBlank { "我" }, avatarUrl = selfAvatar, size = 26.dp, palette = palette)
        } else {
            shown.forEach { m ->
                MemberAvatarCircle(name = m.nickname, avatarUrl = m.avatarUrl, size = 26.dp, palette = palette)
            }
            if (totalOnline > shown.size) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(palette.secondaryButtonContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "+${totalOnline - shown.size}",
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.onSecondaryButton
                    )
                }
            }
        }
    }
}

@Composable
private fun MemberAvatarCircle(
    name: String,
    avatarUrl: String?,
    size: Dp,
    palette: PlayerExpressivePalette
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(palette.primaryButtonContainer.copy(alpha = 0.78f)),
        contentAlignment = Alignment.Center
    ) {
        if (!avatarUrl.isNullOrBlank()) {
            AsyncImage(
                model = avatarUrl,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Text(
                text = name.trim().take(1).ifEmpty { "?" },
                fontSize = (size.value * 0.42f).sp,
                fontWeight = FontWeight.Bold,
                color = palette.onPrimaryButton
            )
        }
    }
}

@Composable
private fun LivePulseDot(size: Dp, color: Color) {
    val transition = rememberInfiniteTransition(label = "LivePulseDot")
    val alpha by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "LivePulseAlpha"
    )
    Box(
        modifier = Modifier
            .size(size)
            .graphicsLayer { this.alpha = alpha }
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
private fun AnimatedWaveBars(color: Color, barCount: Int = 5) {
    val transition = rememberInfiniteTransition(label = "ListenTogetherWaveBars")
    val baseHeights = listOf(8f, 15f, 11f, 17f, 9f)
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.height(18.dp)
    ) {
        for (i in 0 until barCount) {
            val scaleY by transition.animateFloat(
                initialValue = 0.45f,
                targetValue = 1.05f,
                animationSpec = infiniteRepeatable(
                    animation = tween(
                        durationMillis = 520 + i * 95,
                        easing = FastOutSlowInEasing
                    ),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "WaveBar$i"
            )
            val baseH = baseHeights[i % baseHeights.size]
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height((baseH * scaleY).dp)
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}

private fun copyShareText(context: Context, url: String) {
    runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("网易云一起听", url))
        Toast.makeText(context, "已复制一起听分享链接", Toast.LENGTH_SHORT).show()
    }
}
