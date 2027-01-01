package Akari.NCM.player.core.together

import androidx.compose.runtime.Stable

/**
 * 一起听房间类型（对应网易云官方双人 1v1 与多人派对两套独立协议）。
 */
enum class ListenTogetherRoomKind {
    DUO,
    MULTI
}

/**
 * 多人房间可见性（对应 /api/listen/together/multi/room/create 的 type 字段）。
 */
enum class MultiRoomVisibility(val apiType: Int, val label: String) {
    PRIVATE(1, "私密房"),
    PUBLIC(2, "公开房")
}

/**
 * 多人房间歌曲操作码（对应 /api/listen/together/multi/match/song/operate 的 operate 字段）。
 */
enum class MultiSongOperate(val code: Int) {
    PUSH(1),
    PROMOTE(2),
    APPLAUD(3),
    SKIP(4),
    FAVORITE_ACTIVITY(5),
    REMOVE(7)
}

/**
 * 一起听生命周期阶段。
 */
enum class ListenTogetherPhase {
    IDLE,
    DUO_WAITING,
    DUO_ACTIVE,
    MULTI_MATCHING,
    MULTI_ACTIVE,
    ENDED_BY_PEER
}

@Stable
data class RoomMemberBrief(
    val userId: Long,
    val nickname: String,
    val avatarUrl: String? = null,
    val isHost: Boolean = false
)

@Stable
data class PendingListenInvite(
    val roomId: String,
    val inviterId: String,
    val inviterName: String,
    val inviterAvatarUrl: String? = null,
    val kind: ListenTogetherRoomKind,
    val receivedAtMs: Long = 0L
)

@Stable
data class MultiQueueTrack(
    val songId: String,
    val bizId: String,
    val title: String,
    val artist: String = "",
    val recommenderName: String = "",
    val recommenderUserId: Long = 0L,
    val isMine: Boolean = false
)

@Stable
data class ListenTogetherUiState(
    val isLoggedIn: Boolean = false,
    val phase: ListenTogetherPhase = ListenTogetherPhase.IDLE,
    val roomId: String? = null,
    val roomKind: ListenTogetherRoomKind = ListenTogetherRoomKind.DUO,
    val multiVisibility: MultiRoomVisibility = MultiRoomVisibility.PUBLIC,
    val selfUserId: Long = 0L,
    val selfNickname: String = "",
    val selfAvatarUrl: String? = null,
    val partner: RoomMemberBrief? = null,
    val members: List<RoomMemberBrief> = emptyList(),
    val onlineCount: Int = 0,
    val joinedAtElapsedMs: Long = 0L,
    val pendingInvite: PendingListenInvite? = null,
    val currentSongId: String? = null,
    val currentSongBizId: String? = null,
    val currentRecommenderName: String? = null,
    val currentApplaudCount: Int = 0,
    val multiWaitQueue: List<MultiQueueTrack> = emptyList(),
    val pushCooldownSec: Int = 0,
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val endedReason: String? = null
) {
    val isInRoom: Boolean
        get() = phase == ListenTogetherPhase.DUO_WAITING ||
            phase == ListenTogetherPhase.DUO_ACTIVE ||
            phase == ListenTogetherPhase.MULTI_ACTIVE

    val isActivelySyncing: Boolean
        get() = phase == ListenTogetherPhase.DUO_ACTIVE ||
            phase == ListenTogetherPhase.MULTI_ACTIVE

    val hasPendingInvite: Boolean
        get() = phase == ListenTogetherPhase.IDLE && pendingInvite != null

    /**
     * 构造供分享的官方链接。
     */
    fun buildShareUrl(): String? {
        val rid = roomId?.takeIf { it.isNotBlank() } ?: return null
        val uid = selfUserId.takeIf { it > 0L }?.toString() ?: "0"
        return when (roomKind) {
            ListenTogetherRoomKind.DUO ->
                "https://st.music.163.com/listen-together/share/?roomId=$rid&inviterId=$uid"
            ListenTogetherRoomKind.MULTI ->
                "https://st.music.163.com/listen-together/multishare/index.html?roomId=$rid&inviterUid=$uid&isFLT=false"
        }
    }
}

@Stable
data class ListenTogetherCallbacks(
    val onRefreshInvites: () -> Unit = {},
    val onAcceptInvite: (PendingListenInvite) -> Unit = {},
    val onDismissInvite: () -> Unit = {},
    val onCreateDuoRoom: () -> Unit = {},
    val onJoinByInput: (rawInput: String, preferredKind: ListenTogetherRoomKind) -> Unit = { _, _ -> },
    val onEndRoom: () -> Unit = {},
    val onForceSyncNow: () -> Unit = {},
    val onPushMyQueueToDuo: () -> Unit = {},
    val onCreateMultiRoom: (MultiRoomVisibility) -> Unit = {},
    val onStartMultiMatch: () -> Unit = {},
    val onCancelMultiMatch: () -> Unit = {},
    val onChangeMultiRoom: () -> Unit = {},
    val onPushCurrentSongMulti: () -> Unit = {},
    val onApplaudCurrentMulti: () -> Unit = {},
    val onSkipCurrentMulti: () -> Unit = {},
    val onPromoteMultiTrack: (MultiQueueTrack) -> Unit = {},
    val onRemoveMultiTrack: (MultiQueueTrack) -> Unit = {},
    val onRefreshMultiQueue: () -> Unit = {},
    val onAcknowledgeEnded: () -> Unit = {},
    val onClearStatusMessage: () -> Unit = {}
)
