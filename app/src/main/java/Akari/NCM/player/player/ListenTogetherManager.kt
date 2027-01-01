package Akari.NCM.player.player

import Akari.NCM.player.api.MultiRoomSnapshot
import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.api.NcmListenTogetherApi
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.AudioQualityClassifier
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaylistSourceType
import Akari.NCM.player.core.together.DriftCorrectionAction
import Akari.NCM.player.core.together.ListenTogetherCallbacks
import Akari.NCM.player.core.together.ListenTogetherLinkParser
import Akari.NCM.player.core.together.ListenTogetherPhase
import Akari.NCM.player.core.together.ListenTogetherRoomKind
import Akari.NCM.player.core.together.ListenTogetherSyncPolicy
import Akari.NCM.player.core.together.ListenTogetherUiState
import Akari.NCM.player.core.together.MultiQueueTrack
import Akari.NCM.player.core.together.MultiRoomVisibility
import Akari.NCM.player.core.together.MultiSongOperate
import Akari.NCM.player.core.together.PendingListenInvite
import Akari.NCM.player.core.together.RoomMemberBrief
import Akari.NCM.player.data.UserSessionManager
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 播放引擎与一起听状态机之间的轻量桥接接口，避免双向循环依赖并保障远端同步防回环。
 */
interface ListenTogetherEngineBridge {
    fun currentMedia(): PlayableMedia?
    fun currentPlaylist(): List<PlayableMedia>
    fun playlistSourceType(): PlaylistSourceType
    fun isPlaying(): Boolean
    fun currentPositionMs(): Long
    fun durationMs(): Long
    fun isUsbBitPerfectActive(): Boolean
    fun applyRemotePlayTrack(media: PlayableMedia.Online, positionMs: Long, shouldPlay: Boolean)
    fun applyRemotePlaylist(items: List<PlayableMedia.Online>, targetSongId: String?, positionMs: Long, shouldPlay: Boolean)
    fun applyRemotePlayPause(shouldPlay: Boolean)
    fun applyRemoteSeek(positionMs: Long)
}

/**
 * 网易云官方「一起听（双人 1v1 + 多人派对）」核心状态机与同步引擎。
 */
class ListenTogetherManager(
    private val scope: CoroutineScope,
    private val ncmApi: NcmApi,
    private val sessionManager: UserSessionManager,
    private val engineBridge: ListenTogetherEngineBridge
) {
    companion object {
        private const val TAG = "AME_LT_MGR"
        private const val DUO_POLL_INTERVAL_MS = 2_500L
        private const val MULTI_MATCH_POLL_INTERVAL_MS = 2_500L
        private const val PLAY_COMMAND_THROTTLE_MS = 350L
    }

    private val _state = MutableStateFlow(buildInitialState())
    val state: StateFlow<ListenTogetherUiState> = _state.asStateFlow()

    private val applyingRemoteDepth = AtomicInteger(0)
    private val clientSeqCounter = AtomicLong(1L)
    private val playlistVersionCounter = AtomicLong(1L)

    @Volatile
    private var lastAppliedRemoteSeq: Long = 0L

    @Volatile
    private var lastHardSeekElapsedMs: Long = 0L

    @Volatile
    private var lastPlayCommandSentElapsedMs: Long = 0L

    @Volatile
    private var lastReportedSongId: String? = null

    private var syncLoopJob: Job? = null
    private var matchPollJob: Job? = null
    private var cooldownJob: Job? = null
    private var sessionObserverJob: Job? = null
    private var ignoredInviteRoomIds = mutableSetOf<String>()

    val isApplyingRemoteSync: Boolean
        get() = applyingRemoteDepth.get() > 0

    val callbacks: ListenTogetherCallbacks = ListenTogetherCallbacks(
        onRefreshInvites = ::refreshInvites,
        onAcceptInvite = ::acceptInvite,
        onDismissInvite = ::dismissPendingInvite,
        onCreateDuoRoom = ::createDuoRoom,
        onJoinByInput = ::joinByRawInput,
        onEndRoom = ::endCurrentRoom,
        onForceSyncNow = ::forceSyncNow,
        onPushMyQueueToDuo = ::pushCurrentQueueToDuo,
        onCreateMultiRoom = ::createMultiRoom,
        onStartMultiMatch = ::startMultiMatch,
        onCancelMultiMatch = ::cancelMultiMatch,
        onChangeMultiRoom = ::changeMultiRoom,
        onPushCurrentSongMulti = ::pushCurrentSongToMulti,
        onApplaudCurrentMulti = ::applaudCurrentMultiSong,
        onSkipCurrentMulti = ::skipCurrentMultiSong,
        onPromoteMultiTrack = ::promoteMultiTrack,
        onRemoveMultiTrack = ::removeMultiTrack,
        onRefreshMultiQueue = ::refreshMultiWaitQueue,
        onAcknowledgeEnded = ::acknowledgeEnded,
        onClearStatusMessage = ::clearStatusMessage
    )

    init {
        sessionObserverJob = scope.launch {
            sessionManager.cookieState.collect {
                syncSessionInfo()
            }
        }
        scope.launch {
            sessionManager.userProfileState.collect {
                syncSessionInfo()
            }
        }
    }

    private fun buildInitialState(): ListenTogetherUiState {
        val loggedIn = sessionManager.isLoggedIn()
        val profile = sessionManager.getActiveProfile()
        return ListenTogetherUiState(
            isLoggedIn = loggedIn,
            selfUserId = profile.userId,
            selfNickname = profile.nickname,
            selfAvatarUrl = profile.avatarUrl.takeIf { it.isNotBlank() }
        )
    }

    private fun syncSessionInfo() {
        val loggedIn = sessionManager.isLoggedIn()
        val profile = sessionManager.getActiveProfile()
        _state.update { cur ->
            if (!loggedIn && cur.phase != ListenTogetherPhase.IDLE) {
                stopAllLoops()
                cur.copy(
                    isLoggedIn = false,
                    phase = ListenTogetherPhase.IDLE,
                    roomId = null,
                    partner = null,
                    members = emptyList(),
                    onlineCount = 0,
                    pendingInvite = null,
                    multiWaitQueue = emptyList(),
                    selfUserId = 0L,
                    selfNickname = profile.nickname,
                    selfAvatarUrl = profile.avatarUrl.takeIf { it.isNotBlank() }
                )
            } else {
                cur.copy(
                    isLoggedIn = loggedIn,
                    selfUserId = profile.userId,
                    selfNickname = profile.nickname,
                    selfAvatarUrl = profile.avatarUrl.takeIf { it.isNotBlank() }
                )
            }
        }
    }

    private inline fun withRemoteSyncApplied(block: () -> Unit) {
        applyingRemoteDepth.incrementAndGet()
        try {
            block()
        } finally {
            applyingRemoteDepth.decrementAndGet()
        }
    }

    private fun resolveCurrentOnlineSongId(): String? {
        val current = engineBridge.currentMedia() ?: return null
        return when (current) {
            is PlayableMedia.Online -> current.id.takeIf { it.toLongOrNull() != null }
            is PlayableMedia.LocalNcm -> AudioQualityClassifier.extractValidNcmSongId(
                media = current,
                playlistSourceType = engineBridge.playlistSourceType()
            )
        }
    }

    // ════════════════════════════════════════════════════════════════════════════
    // 本地播放事件上报（仅双人 1v1 双向控制模式）
    // ════════════════════════════════════════════════════════════════════════════

    fun onLocalPlaybackAction(commandType: String, positionMs: Long = engineBridge.currentPositionMs()) {
        if (isApplyingRemoteSync) return
        val cur = _state.value
        if (cur.phase != ListenTogetherPhase.DUO_ACTIVE && cur.phase != ListenTogetherPhase.DUO_WAITING) return
        val roomId = cur.roomId ?: return
        val targetSongId = resolveCurrentOnlineSongId() ?: return

        val now = SystemClock.elapsedRealtime()
        if (commandType == "SEEK" && (now - lastPlayCommandSentElapsedMs) < PLAY_COMMAND_THROTTLE_MS) {
            return
        }
        lastPlayCommandSentElapsedMs = now

        val formerSongId = lastReportedSongId ?: "-1"
        lastReportedSongId = targetSongId
        val playStatus = if (commandType == "PAUSE") "PAUSE" else if (commandType == "PLAY") "PLAY" else {
            if (engineBridge.isPlaying()) "PLAY" else "PAUSE"
        }
        val seq = clientSeqCounter.incrementAndGet()

        scope.launch(Dispatchers.IO) {
            NcmListenTogetherApi.reportDuoPlayCommand(
                ncmApi = ncmApi,
                roomId = roomId,
                commandType = commandType,
                progressMs = positionMs,
                playStatus = playStatus,
                formerSongId = formerSongId,
                targetSongId = targetSongId,
                clientSeq = seq
            )
        }
    }

    // ════════════════════════════════════════════════════════════════════════════
    // 邀请刷新与状态恢复
    // ════════════════════════════════════════════════════════════════════════════

    fun refreshInvites() {
        if (!sessionManager.isLoggedIn()) {
            _state.update { it.copy(isLoggedIn = false, statusMessage = "请先登录网易云音乐账号") }
            return
        }
        scope.launch {
            _state.update { it.copy(isBusy = true, statusMessage = null) }
            val selfUid = sessionManager.getActiveProfile().userId

            // 1. 先检查当前账号是否已在活跃的双人或多人房间中（支持恢复）
            val duoStatus = NcmListenTogetherApi.getDuoStatus(ncmApi)
            if (duoStatus.inRoom && !duoStatus.roomId.isNullOrBlank()) {
                val partner = duoStatus.roomUsers.firstOrNull { it.userId != selfUid }
                enterDuoRoom(duoStatus.roomId, partner, isWaiting = partner == null)
                return@launch
            }

            val multiStatus = NcmListenTogetherApi.getMultiRoomStatus(ncmApi)
            if (multiStatus.success && multiStatus.data != null) {
                enterMultiRoom(multiStatus.data)
                return@launch
            }

            // 2. 扫描私信收件箱最近邀请（type: 23 卡片双重解码）
            val invite = NcmListenTogetherApi.fetchPendingInviteFromInbox(ncmApi, selfUid)
            val validInvite = invite?.takeIf { it.roomId !in ignoredInviteRoomIds }
            _state.update {
                it.copy(
                    isBusy = false,
                    pendingInvite = validInvite,
                    statusMessage = if (validInvite != null) {
                        "发现来自 ${validInvite.inviterName} 的一起听邀请"
                    } else {
                        "暂无新的一起听邀请"
                    }
                )
            }
        }
    }

    fun dismissPendingInvite() {
        val rid = _state.value.pendingInvite?.roomId
        if (rid != null) {
            ignoredInviteRoomIds.add(rid)
        }
        _state.update { it.copy(pendingInvite = null) }
    }

    fun acceptInvite(invite: PendingListenInvite) {
        if (!sessionManager.isLoggedIn()) return
        scope.launch {
            _state.update { it.copy(isBusy = true, statusMessage = null) }
            when (invite.kind) {
                ListenTogetherRoomKind.DUO -> {
                    val res = NcmListenTogetherApi.acceptDuoInvite(ncmApi, invite.roomId, invite.inviterId)
                    if (res.code == 200 && !res.roomId.isNullOrBlank()) {
                        val partner = RoomMemberBrief(
                            userId = invite.inviterId.toLongOrNull() ?: 0L,
                            nickname = invite.inviterName,
                            avatarUrl = invite.inviterAvatarUrl
                        )
                        enterDuoRoom(res.roomId, partner, isWaiting = false)
                    } else {
                        _state.update {
                            it.copy(
                                isBusy = false,
                                pendingInvite = null,
                                statusMessage = res.rawMessage ?: "邀请已失效或无法加入"
                            )
                        }
                    }
                }
                ListenTogetherRoomKind.MULTI -> {
                    val joinRes = NcmListenTogetherApi.ackJoinMultiRoom(ncmApi, invite.roomId, invite.inviterId)
                    if (joinRes.success && joinRes.data != null) {
                        enterMultiRoom(joinRes.data)
                    } else {
                        _state.update {
                            it.copy(
                                isBusy = false,
                                pendingInvite = null,
                                statusMessage = joinRes.message ?: "加入多人房间失败"
                            )
                        }
                    }
                }
            }
        }
    }

    // ════════════════════════════════════════════════════════════════════════════
    // 双人 1v1 房间操作
    // ════════════════════════════════════════════════════════════════════════════

    fun createDuoRoom() {
        if (!sessionManager.isLoggedIn()) {
            _state.update { it.copy(statusMessage = "请先登录网易云音乐账号") }
            return
        }
        scope.launch {
            _state.update { it.copy(isBusy = true, statusMessage = null) }
            val res = NcmListenTogetherApi.createDuoRoom(ncmApi)
            if (res.code == 200 && !res.roomId.isNullOrBlank()) {
                enterDuoRoom(res.roomId, partner = null, isWaiting = true)
            } else {
                _state.update {
                    it.copy(isBusy = false, statusMessage = res.rawMessage ?: "创建双人房间失败")
                }
            }
        }
    }

    fun joinByRawInput(rawInput: String, preferredKind: ListenTogetherRoomKind) {
        if (!sessionManager.isLoggedIn()) {
            _state.update { it.copy(statusMessage = "请先登录网易云音乐账号") }
            return
        }
        val parsed = ListenTogetherLinkParser.parseInviteOrRoomInput(rawInput, fallbackKind = preferredKind)
        if (parsed == null) {
            _state.update { it.copy(statusMessage = "未能识别有效的房间号或分享链接") }
            return
        }
        scope.launch {
            _state.update { it.copy(isBusy = true, statusMessage = null) }
            when (parsed.kind) {
                ListenTogetherRoomKind.DUO -> {
                    val joinable = NcmListenTogetherApi.checkDuoRoom(ncmApi, parsed.roomId)
                    if (!joinable) {
                        _state.update { it.copy(isBusy = false, statusMessage = "该房间不存在或已失效") }
                        return@launch
                    }
                    val inviter = parsed.inviterId ?: "0"
                    val acc = NcmListenTogetherApi.acceptDuoInvite(ncmApi, parsed.roomId, inviter)
                    if (acc.code == 200 && !acc.roomId.isNullOrBlank()) {
                        enterDuoRoom(acc.roomId, partner = null, isWaiting = false)
                    } else {
                        _state.update {
                            it.copy(isBusy = false, statusMessage = acc.rawMessage ?: "加入双人房间失败")
                        }
                    }
                }
                ListenTogetherRoomKind.MULTI -> {
                    val inviterUid = parsed.inviterId ?: "0"
                    val preview = NcmListenTogetherApi.previewMultiInvite(ncmApi, parsed.roomId, inviterUid)
                    if (!preview.success && preview.data.equals("EXPIRED", ignoreCase = true)) {
                        _state.update { it.copy(isBusy = false, statusMessage = "多人邀请链接已过期") }
                        return@launch
                    }
                    val ack = NcmListenTogetherApi.ackJoinMultiRoom(ncmApi, parsed.roomId, inviterUid)
                    if (ack.success && ack.data != null) {
                        enterMultiRoom(ack.data)
                    } else {
                        _state.update {
                            it.copy(isBusy = false, statusMessage = ack.message ?: "加入多人房间失败")
                        }
                    }
                }
            }
        }
    }

    private fun enterDuoRoom(roomId: String, partner: RoomMemberBrief?, isWaiting: Boolean) {
        stopAllLoops()
        lastAppliedRemoteSeq = 0L
        lastHardSeekElapsedMs = 0L
        lastReportedSongId = resolveCurrentOnlineSongId()
        _state.update {
            it.copy(
                isBusy = false,
                phase = if (isWaiting) ListenTogetherPhase.DUO_WAITING else ListenTogetherPhase.DUO_ACTIVE,
                roomKind = ListenTogetherRoomKind.DUO,
                roomId = roomId,
                partner = partner,
                members = listOfNotNull(partner),
                onlineCount = if (partner != null) 2 else 1,
                joinedAtElapsedMs = SystemClock.elapsedRealtime(),
                pendingInvite = null,
                endedReason = null,
                statusMessage = null
            )
        }
        startDuoSyncLoop(roomId)
    }

    private fun startDuoSyncLoop(roomId: String) {
        syncLoopJob?.cancel()
        syncLoopJob = scope.launch {
            while (isActive) {
                pollDuoRoomOnce(roomId, forceAlign = false)
                delay(DUO_POLL_INTERVAL_MS)
            }
        }
    }

    private suspend fun pollDuoRoomOnce(roomId: String, forceAlign: Boolean) {
        val currentSongId = resolveCurrentOnlineSongId() ?: "0"
        val playStatus = if (engineBridge.isPlaying()) "PLAY" else "PAUSE"
        val progressMs = engineBridge.currentPositionMs()

        // 1. 心跳保活 & 检测对方关房 (488)
        val hb = NcmListenTogetherApi.sendDuoHeartbeat(
            ncmApi = ncmApi,
            roomId = roomId,
            songId = currentSongId,
            playStatus = playStatus,
            progressMs = progressMs
        )
        if (hb.isRoomClosed) {
            AppLogger.i(TAG, "Duo room $roomId closed by peer (code=488)")
            handlePeerClosedRoom("对方已关闭房间")
            return
        }

        // 2. 若仍在等待对方加入，顺带查一次 status 以捕获对方资料
        val curState = _state.value
        if (curState.phase == ListenTogetherPhase.DUO_WAITING || curState.partner == null) {
            val st = NcmListenTogetherApi.getDuoStatus(ncmApi)
            val partner = st.roomUsers.firstOrNull { it.userId != curState.selfUserId }
            if (partner != null) {
                _state.update {
                    it.copy(
                        phase = ListenTogetherPhase.DUO_ACTIVE,
                        partner = partner,
                        members = listOf(partner),
                        onlineCount = 2
                    )
                }
            }
        }

        // 3. 获取房间同步播放指令与列表
        val syncData = NcmListenTogetherApi.getDuoSyncPlaylist(ncmApi, roomId)
        if (syncData.code != 200) return

        val remoteSongId = syncData.targetSongId
        val remotePlaying = syncData.playStatus.equals("PLAY", ignoreCase = true)
        val remotePosMs = syncData.progressMs
        val isNewSeq = syncData.clientSeq > lastAppliedRemoteSeq && syncData.clientSeq > 0L

        if (isNewSeq || forceAlign) {
            if (syncData.clientSeq > lastAppliedRemoteSeq) {
                lastAppliedRemoteSeq = syncData.clientSeq
            }
            applyRemotePlaybackState(
                remoteSongId = remoteSongId,
                remotePositionMs = remotePosMs,
                remotePlaying = remotePlaying,
                displayListIds = syncData.displayList,
                forceAlign = forceAlign
            )
        }
    }

    fun pushCurrentQueueToDuo() {
        val roomId = _state.value.roomId ?: return
        if (_state.value.roomKind != ListenTogetherRoomKind.DUO) return
        val songIds = engineBridge.currentPlaylist().mapNotNull { media ->
            when (media) {
                is PlayableMedia.Online -> media.id.takeIf { it.toLongOrNull() != null }
                is PlayableMedia.LocalNcm -> AudioQualityClassifier.extractValidNcmSongId(
                    media = media,
                    playlistSourceType = engineBridge.playlistSourceType()
                )
            }
        }.distinct().take(200)
        if (songIds.isEmpty()) {
            _state.update { it.copy(statusMessage = "当前队列无可同步的在线曲目") }
            return
        }
        scope.launch {
            _state.update { it.copy(isBusy = true) }
            val ok = NcmListenTogetherApi.reportDuoSyncListCommand(
                ncmApi = ncmApi,
                roomId = roomId,
                commandType = "REPLACE",
                userId = _state.value.selfUserId,
                version = playlistVersionCounter.incrementAndGet(),
                displayList = songIds
            )
            _state.update {
                it.copy(
                    isBusy = false,
                    statusMessage = if (ok) "已同步 ${songIds.size} 首歌曲到房间" else "同步队列失败"
                )
            }
        }
    }

    // ════════════════════════════════════════════════════════════════════════════
    // 多人派对（Multi）房间操作
    // ════════════════════════════════════════════════════════════════════════════

    fun createMultiRoom(visibility: MultiRoomVisibility) {
        if (!sessionManager.isLoggedIn()) {
            _state.update { it.copy(statusMessage = "请先登录网易云音乐账号") }
            return
        }
        val songId = resolveCurrentOnlineSongId()
        if (songId == null) {
            _state.update { it.copy(statusMessage = "请先播放一首网易云在线歌曲再建房") }
            return
        }
        scope.launch {
            _state.update { it.copy(isBusy = true, multiVisibility = visibility, statusMessage = null) }
            val res = NcmListenTogetherApi.createMultiRoom(ncmApi, visibility, songId)
            if (res.success && res.data != null) {
                enterMultiRoom(res.data, visibility)
            } else {
                _state.update { it.copy(isBusy = false, statusMessage = res.message ?: "创建多人房间失败") }
            }
        }
    }

    fun startMultiMatch() {
        if (!sessionManager.isLoggedIn()) {
            _state.update { it.copy(statusMessage = "请先登录网易云音乐账号") }
            return
        }
        val songId = resolveCurrentOnlineSongId()
        if (songId == null) {
            _state.update { it.copy(statusMessage = "请先播放一首在线歌曲以发起匹配") }
            return
        }
        stopAllLoops()
        scope.launch {
            _state.update {
                it.copy(
                    isBusy = true,
                    phase = ListenTogetherPhase.MULTI_MATCHING,
                    roomKind = ListenTogetherRoomKind.MULTI,
                    statusMessage = null
                )
            }
            val res = NcmListenTogetherApi.startMultiMatch(ncmApi, songId)
            if (!res.success) {
                _state.update {
                    it.copy(
                        isBusy = false,
                        phase = ListenTogetherPhase.IDLE,
                        statusMessage = res.message ?: "发起匹配失败"
                    )
                }
                return@launch
            }
            _state.update { it.copy(isBusy = false) }
            startMultiMatchPollLoop()
        }
    }

    private fun startMultiMatchPollLoop() {
        matchPollJob?.cancel()
        matchPollJob = scope.launch {
            val deadline = SystemClock.elapsedRealtime() + 45_000L
            while (isActive && SystemClock.elapsedRealtime() < deadline) {
                delay(MULTI_MATCH_POLL_INTERVAL_MS)
                val statusRes = NcmListenTogetherApi.getMultiRoomStatus(ncmApi)
                if (statusRes.success && statusRes.data != null) {
                    enterMultiRoom(statusRes.data)
                    return@launch
                }
            }
            if (isActive && _state.value.phase == ListenTogetherPhase.MULTI_MATCHING) {
                NcmListenTogetherApi.cancelMultiMatch(ncmApi)
                _state.update {
                    it.copy(
                        phase = ListenTogetherPhase.IDLE,
                        statusMessage = "匹配超时，可稍后重试"
                    )
                }
            }
        }
    }

    fun cancelMultiMatch() {
        matchPollJob?.cancel()
        matchPollJob = null
        scope.launch {
            NcmListenTogetherApi.cancelMultiMatch(ncmApi)
            _state.update {
                it.copy(
                    isBusy = false,
                    phase = ListenTogetherPhase.IDLE,
                    statusMessage = null
                )
            }
        }
    }

    fun changeMultiRoom() {
        val roomId = _state.value.roomId ?: return
        stopAllLoops()
        scope.launch {
            _state.update { it.copy(isBusy = true) }
            NcmListenTogetherApi.exitMultiRoom(ncmApi, roomId, exitType = "CHANGE_ROOM")
            _state.update { it.copy(roomId = null, multiWaitQueue = emptyList(), isBusy = false) }
            startMultiMatch()
        }
    }

    private fun enterMultiRoom(
        snapshot: MultiRoomSnapshot,
        overrideVisibility: MultiRoomVisibility? = null
    ) {
        stopAllLoops()
        lastHardSeekElapsedMs = 0L
        val vis = overrideVisibility ?: if (snapshot.roomBizType == 1) {
            MultiRoomVisibility.PRIVATE
        } else {
            MultiRoomVisibility.PUBLIC
        }
        _state.update {
            it.copy(
                isBusy = false,
                phase = ListenTogetherPhase.MULTI_ACTIVE,
                roomKind = ListenTogetherRoomKind.MULTI,
                multiVisibility = vis,
                roomId = snapshot.roomId,
                members = snapshot.members,
                onlineCount = snapshot.onlineNums.coerceAtLeast(snapshot.members.size.coerceAtLeast(1)),
                joinedAtElapsedMs = SystemClock.elapsedRealtime(),
                pendingInvite = null,
                currentSongId = snapshot.currentSongId,
                currentSongBizId = snapshot.currentSongBizId,
                currentRecommenderName = snapshot.recommenderName,
                endedReason = null,
                statusMessage = null
            )
        }
        startMultiSyncLoop(snapshot.roomId, snapshot.heartBeatDurationSec)
        refreshMultiWaitQueue()
        scope.launch {
            applyRemotePlaybackState(
                remoteSongId = snapshot.currentSongId,
                remotePositionMs = snapshot.playedTimeMs,
                remotePlaying = true,
                displayListIds = emptyList(),
                forceAlign = true
            )
        }
    }

    private fun startMultiSyncLoop(roomId: String, initialIntervalSec: Int) {
        syncLoopJob?.cancel()
        syncLoopJob = scope.launch {
            var intervalMs = (initialIntervalSec.coerceIn(3, 12)) * 1000L
            var tick = 0
            while (isActive) {
                delay(intervalMs)
                val hb = NcmListenTogetherApi.sendMultiHeartbeat(ncmApi, roomId)
                if (hb.code == 488) {
                    handlePeerClosedRoom("多人房间已结束")
                    return@launch
                }
                val snap = hb.data
                if (hb.success && snap != null) {
                    intervalMs = (snap.heartBeatDurationSec.coerceIn(3, 12)) * 1000L
                    val songChanged = snap.currentSongBizId != null &&
                        snap.currentSongBizId != _state.value.currentSongBizId
                    _state.update {
                        it.copy(
                            currentSongId = snap.currentSongId ?: it.currentSongId,
                            currentSongBizId = snap.currentSongBizId ?: it.currentSongBizId,
                            currentRecommenderName = snap.recommenderName ?: it.currentRecommenderName
                        )
                    }
                    applyRemotePlaybackState(
                        remoteSongId = snap.currentSongId,
                        remotePositionMs = snap.playedTimeMs,
                        remotePlaying = true,
                        displayListIds = emptyList(),
                        forceAlign = songChanged
                    )
                    if (songChanged || tick % 3 == 0) {
                        val users = NcmListenTogetherApi.getMultiRoomUsers(ncmApi, roomId)
                        val queue = NcmListenTogetherApi.getMultiWaitSongList(ncmApi, roomId, _state.value.selfUserId)
                        _state.update {
                            it.copy(
                                members = if (users.isNotEmpty()) users else it.members,
                                onlineCount = if (users.isNotEmpty()) users.size else it.onlineCount,
                                multiWaitQueue = queue
                            )
                        }
                    }
                }
                tick++
            }
        }
    }

    fun refreshMultiWaitQueue() {
        val roomId = _state.value.roomId ?: return
        if (_state.value.roomKind != ListenTogetherRoomKind.MULTI) return
        scope.launch {
            val queue = NcmListenTogetherApi.getMultiWaitSongList(ncmApi, roomId, _state.value.selfUserId)
            val users = NcmListenTogetherApi.getMultiRoomUsers(ncmApi, roomId)
            _state.update {
                it.copy(
                    multiWaitQueue = queue,
                    members = if (users.isNotEmpty()) users else it.members,
                    onlineCount = if (users.isNotEmpty()) users.size else it.onlineCount
                )
            }
        }
    }

    fun pushCurrentSongToMulti() {
        val cur = _state.value
        val roomId = cur.roomId ?: return
        if (cur.pushCooldownSec > 0) return
        val songId = resolveCurrentOnlineSongId()
        if (songId == null) {
            _state.update { it.copy(statusMessage = "当前曲目无网易云在线 ID，无法推歌") }
            return
        }
        scope.launch {
            val res = NcmListenTogetherApi.operateMultiSong(
                ncmApi = ncmApi,
                roomId = roomId,
                songId = songId,
                bizId = "0",
                operate = MultiSongOperate.PUSH
            )
            if (res.success) {
                startPushCooldown(60)
                _state.update { it.copy(statusMessage = "已推荐至房间待播列表") }
                refreshMultiWaitQueue()
            } else {
                if (res.failedCode == 10000) {
                    startPushCooldown(60)
                }
                _state.update { it.copy(statusMessage = res.message ?: "推歌失败") }
            }
        }
    }

    fun applaudCurrentMultiSong() {
        val cur = _state.value
        val roomId = cur.roomId ?: return
        val songId = cur.currentSongId ?: resolveCurrentOnlineSongId() ?: return
        val bizId = cur.currentSongBizId ?: "0"
        scope.launch {
            val res = NcmListenTogetherApi.operateMultiSong(
                ncmApi = ncmApi,
                roomId = roomId,
                songId = songId,
                bizId = bizId,
                operate = MultiSongOperate.APPLAUD
            )
            if (res.success) {
                _state.update { it.copy(currentApplaudCount = it.currentApplaudCount + 1) }
            }
        }
    }

    fun skipCurrentMultiSong() {
        val cur = _state.value
        val roomId = cur.roomId ?: return
        val songId = cur.currentSongId ?: resolveCurrentOnlineSongId() ?: return
        val bizId = cur.currentSongBizId ?: "0"
        scope.launch {
            val res = NcmListenTogetherApi.operateMultiSong(
                ncmApi = ncmApi,
                roomId = roomId,
                songId = songId,
                bizId = bizId,
                operate = MultiSongOperate.SKIP
            )
            _state.update {
                it.copy(statusMessage = if (res.success) "已提交切歌请求" else (res.message ?: "切歌请求被拒绝"))
            }
            if (res.success) {
                forceSyncNow()
            }
        }
    }

    fun promoteMultiTrack(track: MultiQueueTrack) {
        val roomId = _state.value.roomId ?: return
        scope.launch {
            val res = NcmListenTogetherApi.operateMultiSong(
                ncmApi = ncmApi,
                roomId = roomId,
                songId = track.songId,
                bizId = track.bizId,
                operate = MultiSongOperate.PROMOTE
            )
            _state.update {
                it.copy(statusMessage = if (res.success) "已顶歌：${track.title}" else (res.message ?: "顶歌失败"))
            }
            if (res.success) refreshMultiWaitQueue()
        }
    }

    fun removeMultiTrack(track: MultiQueueTrack) {
        val roomId = _state.value.roomId ?: return
        scope.launch {
            val res = NcmListenTogetherApi.operateMultiSong(
                ncmApi = ncmApi,
                roomId = roomId,
                songId = track.songId,
                bizId = track.bizId,
                operate = MultiSongOperate.REMOVE
            )
            _state.update {
                it.copy(statusMessage = if (res.success) "已撤回推荐" else (res.message ?: "撤回失败"))
            }
            if (res.success) refreshMultiWaitQueue()
        }
    }

    private fun startPushCooldown(seconds: Int) {
        cooldownJob?.cancel()
        cooldownJob = scope.launch {
            var remaining = seconds
            while (remaining > 0 && isActive) {
                _state.update { it.copy(pushCooldownSec = remaining) }
                delay(1_000L)
                remaining--
            }
            _state.update { it.copy(pushCooldownSec = 0) }
        }
    }

    // ════════════════════════════════════════════════════════════════════════════
    // 通用同步与退出
    // ════════════════════════════════════════════════════════════════════════════

    fun forceSyncNow() {
        val cur = _state.value
        val roomId = cur.roomId ?: return
        scope.launch {
            when (cur.roomKind) {
                ListenTogetherRoomKind.DUO -> pollDuoRoomOnce(roomId, forceAlign = true)
                ListenTogetherRoomKind.MULTI -> {
                    val hb = NcmListenTogetherApi.sendMultiHeartbeat(ncmApi, roomId)
                    if (hb.code == 488) {
                        handlePeerClosedRoom("多人房间已结束")
                    } else if (hb.success && hb.data != null) {
                        applyRemotePlaybackState(
                            remoteSongId = hb.data.currentSongId,
                            remotePositionMs = hb.data.playedTimeMs,
                            remotePlaying = true,
                            displayListIds = emptyList(),
                            forceAlign = true
                        )
                    }
                }
            }
        }
    }

    fun endCurrentRoom() {
        val cur = _state.value
        val roomId = cur.roomId
        stopAllLoops()
        _state.update {
            it.copy(
                phase = ListenTogetherPhase.IDLE,
                roomId = null,
                partner = null,
                members = emptyList(),
                onlineCount = 0,
                multiWaitQueue = emptyList(),
                currentSongBizId = null,
                currentRecommenderName = null,
                currentApplaudCount = 0,
                pushCooldownSec = 0,
                endedReason = null,
                isBusy = false
            )
        }
        if (!roomId.isNullOrBlank()) {
            scope.launch(Dispatchers.IO) {
                when (cur.roomKind) {
                    ListenTogetherRoomKind.DUO -> NcmListenTogetherApi.endDuoRoom(ncmApi, roomId)
                    ListenTogetherRoomKind.MULTI -> NcmListenTogetherApi.exitMultiRoom(ncmApi, roomId, "NORMAL_END")
                }
            }
        }
    }

    fun acknowledgeEnded() {
        _state.update {
            it.copy(
                phase = ListenTogetherPhase.IDLE,
                endedReason = null,
                statusMessage = null
            )
        }
    }

    fun clearStatusMessage() {
        _state.update { it.copy(statusMessage = null) }
    }

    private fun handlePeerClosedRoom(reason: String) {
        stopAllLoops()
        _state.update {
            it.copy(
                phase = ListenTogetherPhase.ENDED_BY_PEER,
                roomId = null,
                partner = null,
                members = emptyList(),
                onlineCount = 0,
                multiWaitQueue = emptyList(),
                endedReason = reason,
                isBusy = false
            )
        }
    }

    private suspend fun applyRemotePlaybackState(
        remoteSongId: String?,
        remotePositionMs: Long,
        remotePlaying: Boolean,
        displayListIds: List<String>,
        forceAlign: Boolean
    ) {
        val currentSongId = resolveCurrentOnlineSongId()
        val nowElapsed = SystemClock.elapsedRealtime()

        // 1. 远端切歌：拉取详情后在主线程切歌（防回环隔离）
        if (!remoteSongId.isNullOrBlank() && remoteSongId != currentSongId) {
            val idsToFetch = if (displayListIds.isNotEmpty() && displayListIds.contains(remoteSongId)) {
                displayListIds.take(50)
            } else {
                listOf(remoteSongId)
            }
            val resolvedSongs = withContext(Dispatchers.IO) {
                ncmApi.getSongDetails(idsToFetch)
            }
            val targetMedia = resolvedSongs.firstOrNull { it.id == remoteSongId } ?: return
            withContext(Dispatchers.Main) {
                withRemoteSyncApplied {
                    if (resolvedSongs.size > 1) {
                        engineBridge.applyRemotePlaylist(resolvedSongs, remoteSongId, remotePositionMs, remotePlaying)
                    } else {
                        engineBridge.applyRemotePlayTrack(targetMedia, remotePositionMs, remotePlaying)
                    }
                    lastReportedSongId = remoteSongId
                    lastHardSeekElapsedMs = SystemClock.elapsedRealtime()
                }
            }
            return
        }

        // 2. 同曲目：同步播放/暂停（仅双人模式强制同步暂停，多人电台不因他人暂停中断）
        withContext(Dispatchers.Main) {
            if (_state.value.roomKind == ListenTogetherRoomKind.DUO && engineBridge.isPlaying() != remotePlaying) {
                withRemoteSyncApplied {
                    engineBridge.applyRemotePlayPause(remotePlaying)
                }
            }

            // 3. 进度漂移评估与硬对齐（兼容 USB 独占 Bit-Perfect 模式）
            val decision = ListenTogetherSyncPolicy.evaluateDriftCorrection(
                localPositionMs = engineBridge.currentPositionMs(),
                targetPositionMs = remotePositionMs,
                isUsbBitPerfect = engineBridge.isUsbBitPerfectActive(),
                nowElapsedMs = nowElapsed,
                lastSeekElapsedMs = lastHardSeekElapsedMs,
                forceAlign = forceAlign
            )
            if (decision is DriftCorrectionAction.HardSeek) {
                withRemoteSyncApplied {
                    engineBridge.applyRemoteSeek(decision.targetPositionMs)
                    lastHardSeekElapsedMs = nowElapsed
                }
            }
        }
    }

    private fun stopAllLoops() {
        syncLoopJob?.cancel()
        syncLoopJob = null
        matchPollJob?.cancel()
        matchPollJob = null
        cooldownJob?.cancel()
        cooldownJob = null
    }

    fun release() {
        stopAllLoops()
        sessionObserverJob?.cancel()
        sessionObserverJob = null
    }
}
