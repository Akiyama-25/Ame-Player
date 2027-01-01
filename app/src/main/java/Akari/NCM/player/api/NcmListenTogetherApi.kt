package Akari.NCM.player.api

import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.together.ListenTogetherLinkParser
import Akari.NCM.player.core.together.ListenTogetherRoomKind
import Akari.NCM.player.core.together.MultiQueueTrack
import Akari.NCM.player.core.together.MultiRoomVisibility
import Akari.NCM.player.core.together.MultiSongOperate
import Akari.NCM.player.core.together.PendingListenInvite
import Akari.NCM.player.core.together.RoomMemberBrief
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

private val JsonElement?.objOrNull: JsonObject? get() = this as? JsonObject
private val JsonElement?.arrOrNull: JsonArray? get() = this as? JsonArray
private val JsonElement?.strOrNull: String? get() = (this as? JsonPrimitive)?.contentOrNull
private val JsonElement?.longVal: Long? get() = (this as? JsonPrimitive)?.longOrNull
private val JsonElement?.intVal: Int? get() = (this as? JsonPrimitive)?.intOrNull
private val JsonElement?.boolVal: Boolean? get() = (this as? JsonPrimitive)?.booleanOrNull

private const val LT_TAG = "AME_LT_API"

data class DuoRoomStatusResult(
    val code: Int,
    val inRoom: Boolean,
    val roomId: String? = null,
    val roomUsers: List<RoomMemberBrief> = emptyList(),
    val rawMessage: String? = null
)

data class DuoRoomCreateResult(
    val code: Int,
    val roomId: String? = null,
    val rawMessage: String? = null
)

data class DuoHeartbeatResult(
    val code: Int,
    val isRoomClosed: Boolean = (code == 488),
    val rawMessage: String? = null
)

data class DuoSyncPlaylistResult(
    val code: Int,
    val targetSongId: String? = null,
    val formerSongId: String? = null,
    val playStatus: String? = null,
    val progressMs: Long = 0L,
    val commandType: String? = null,
    val clientSeq: Long = 0L,
    val displayList: List<String> = emptyList(),
    val randomList: List<String> = emptyList()
)

data class MultiRoomSnapshot(
    val roomId: String,
    val chatRoomId: String? = null,
    val roomBizType: Int = 2,
    val onlineNums: Int = 0,
    val members: List<RoomMemberBrief> = emptyList(),
    val currentSongId: String? = null,
    val currentSongBizId: String? = null,
    val playedTimeMs: Long = 0L,
    val songDurationMs: Long = 0L,
    val recommenderName: String? = null,
    val heartBeatDurationSec: Int = 5
)

data class MultiApiResult<T>(
    val code: Int,
    val success: Boolean,
    val data: T? = null,
    val failedCode: Int = 0,
    val message: String? = null
)

/**
 * 网易云音乐官方「一起听（双人 1v1 + 多人派对）」API 扩展。
 * 复用 [NcmApi] 现有 [NeteaseDirectClient] 与 Ktor OkHttp 客户端，支持易盾 v3 checkToken。
 */
object NcmListenTogetherApi {

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private suspend fun postEapiJson(
        ncmApi: NcmApi,
        url: String,
        apiPath: String,
        payload: JsonObject
    ): JsonObject? = withContext(Dispatchers.IO) {
        try {
            val body = ncmApi.directClient.postEapi(
                client = ncmApi.client,
                url = url,
                apiPath = apiPath,
                jsonPayload = payload.toString()
            )
            lenientJson.parseToJsonElement(body).objOrNull
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.w(LT_TAG, "EAPI $apiPath failed: ${e.message}")
            null
        }
    }

    private suspend fun postWeapiJson(
        ncmApi: NcmApi,
        url: String,
        payload: JsonObject
    ): JsonObject? = withContext(Dispatchers.IO) {
        try {
            val (body, _) = ncmApi.directClient.postWeapi(
                client = ncmApi.client,
                url = url,
                jsonPayload = payload.toString()
            )
            lenientJson.parseToJsonElement(body).objOrNull
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.w(LT_TAG, "WEAPI $url failed: ${e.message}")
            null
        }
    }

    /**
     * 实时获取易盾 v3 反作弊 checkToken（不缓存）。
     */
    suspend fun fetchCheckTokenV3(ncmApi: NcmApi): String? = withContext(Dispatchers.IO) {
        try {
            val body = withTimeoutOrNull(10_000L) {
                ncmApi.client.get(NeteaseEndpoints.URL_DUN_CHECK_TOKEN_V3).bodyAsText()
            } ?: return@withContext null
            ListenTogetherLinkParser.parseDunCheckTokenV3(body)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.w(LT_TAG, "fetchCheckTokenV3 failed: ${e.message}")
            null
        }
    }

    // ════════════════════════════════════════════════════════════════════════════
    // 1. 双人一起听（1v1）完整 9 接口
    // ════════════════════════════════════════════════════════════════════════════

    suspend fun getDuoStatus(ncmApi: NcmApi): DuoRoomStatusResult {
        val json = postWeapiJson(ncmApi, NeteaseEndpoints.URL_WEAPI_LT_STATUS, buildJsonObject {})
            ?: return DuoRoomStatusResult(code = -1, inRoom = false, rawMessage = "网络请求失败")
        val code = json["code"].intVal ?: -1
        val data = json["data"].objOrNull
        val inRoom = data?.get("inRoom").boolVal == true
        val roomInfo = data?.get("roomInfo").objOrNull
        val roomId = roomInfo?.get("roomId").strOrNull?.takeIf { it.isNotBlank() }
        val users = parseDuoRoomUsers(roomInfo)
        return DuoRoomStatusResult(
            code = code,
            inRoom = inRoom && !roomId.isNullOrBlank(),
            roomId = roomId,
            roomUsers = users,
            rawMessage = json["message"].strOrNull
        )
    }

    suspend fun createDuoRoom(ncmApi: NcmApi): DuoRoomCreateResult {
        val payload = buildJsonObject {
            put("refer", "songplay_more")
        }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_ROOM_CREATE,
            NeteaseEndpoints.PATH_EAPI_LT_ROOM_CREATE,
            payload
        ) ?: return DuoRoomCreateResult(code = -1, rawMessage = "网络请求失败")
        val code = json["code"].intVal ?: -1
        val data = json["data"].objOrNull
        val roomId = data?.get("roomInfo").objOrNull?.get("roomId").strOrNull
            ?: data?.get("roomId").strOrNull
        return DuoRoomCreateResult(
            code = code,
            roomId = roomId?.takeIf { it.isNotBlank() },
            rawMessage = json["message"].strOrNull ?: data?.get("message").strOrNull
        )
    }

    suspend fun checkDuoRoom(ncmApi: NcmApi, roomId: String): Boolean {
        val payload = buildJsonObject { put("roomId", roomId) }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_ROOM_CHECK,
            NeteaseEndpoints.PATH_EAPI_LT_ROOM_CHECK,
            payload
        ) ?: return false
        val code = json["code"].intVal ?: -1
        val joinable = json["data"].objOrNull?.get("joinable").boolVal
        return code == 200 && (joinable != false)
    }

    suspend fun acceptDuoInvite(
        ncmApi: NcmApi,
        roomId: String,
        inviterId: String
    ): DuoRoomCreateResult {
        val payload = buildJsonObject {
            put("refer", "inbox_invite")
            put("roomId", roomId)
            put("inviterId", inviterId)
        }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_ACCEPT,
            NeteaseEndpoints.PATH_EAPI_LT_ACCEPT,
            payload
        ) ?: return DuoRoomCreateResult(code = -1, rawMessage = "网络请求失败")
        val code = json["code"].intVal ?: -1
        val data = json["data"].objOrNull
        val resolvedRoomId = data?.get("roomInfo").objOrNull?.get("roomId").strOrNull
            ?.takeIf { it.isNotBlank() }
            ?: if (code == 200) roomId else null
        return DuoRoomCreateResult(
            code = code,
            roomId = resolvedRoomId,
            rawMessage = json["message"].strOrNull ?: data?.get("message").strOrNull
        )
    }

    suspend fun endDuoRoom(ncmApi: NcmApi, roomId: String): Boolean {
        val payload = buildJsonObject { put("roomId", roomId) }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_END,
            NeteaseEndpoints.PATH_EAPI_LT_END,
            payload
        ) ?: return false
        return (json["code"].intVal ?: -1) == 200
    }

    suspend fun sendDuoHeartbeat(
        ncmApi: NcmApi,
        roomId: String,
        songId: String,
        playStatus: String,
        progressMs: Long
    ): DuoHeartbeatResult {
        val payload = buildJsonObject {
            put("roomId", roomId)
            put("songId", songId.ifBlank { "0" })
            put("playStatus", playStatus)
            put("progress", progressMs.coerceAtLeast(0L).toString())
        }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_HEARTBEAT,
            NeteaseEndpoints.PATH_EAPI_LT_HEARTBEAT,
            payload
        ) ?: return DuoHeartbeatResult(code = -1, isRoomClosed = false, rawMessage = "网络超时")
        val code = json["code"].intVal ?: -1
        return DuoHeartbeatResult(
            code = code,
            isRoomClosed = code == 488,
            rawMessage = json["message"].strOrNull
        )
    }

    suspend fun reportDuoPlayCommand(
        ncmApi: NcmApi,
        roomId: String,
        commandType: String,
        progressMs: Long,
        playStatus: String,
        formerSongId: String,
        targetSongId: String,
        clientSeq: Long
    ): Boolean {
        val commandInfo = buildJsonObject {
            put("commandType", commandType)
            put("progress", progressMs.coerceAtLeast(0L))
            put("playStatus", playStatus)
            put("formerSongId", formerSongId.ifBlank { "-1" })
            put("targetSongId", targetSongId.ifBlank { "-1" })
            put("clientSeq", clientSeq)
        }.toString()
        val payload = buildJsonObject {
            put("roomId", roomId)
            put("commandInfo", commandInfo)
        }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_PLAY_COMMAND,
            NeteaseEndpoints.PATH_EAPI_LT_PLAY_COMMAND,
            payload
        ) ?: return false
        return (json["code"].intVal ?: -1) == 200
    }

    suspend fun getDuoSyncPlaylist(ncmApi: NcmApi, roomId: String): DuoSyncPlaylistResult {
        val payload = buildJsonObject { put("roomId", roomId) }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_SYNC_PLAYLIST_GET,
            NeteaseEndpoints.PATH_EAPI_LT_SYNC_PLAYLIST_GET,
            payload
        ) ?: return DuoSyncPlaylistResult(code = -1)
        val code = json["code"].intVal ?: -1
        val data = json["data"].objOrNull
        val cmd = data?.get("playCommand").objOrNull
        val playlist = data?.get("playlist").objOrNull
        val displayList = playlist?.get("displayList").arrOrNull
            ?.mapNotNull { it.strOrNull?.takeIf { s -> s.isNotBlank() } }
            ?: emptyList()
        val randomList = playlist?.get("randomList").arrOrNull
            ?.mapNotNull { it.strOrNull?.takeIf { s -> s.isNotBlank() } }
            ?: emptyList()
        return DuoSyncPlaylistResult(
            code = code,
            targetSongId = cmd?.get("targetSongId").strOrNull?.takeIf { it.isNotBlank() && it != "-1" },
            formerSongId = cmd?.get("formerSongId").strOrNull?.takeIf { it.isNotBlank() && it != "-1" },
            playStatus = cmd?.get("playStatus").strOrNull,
            progressMs = cmd?.get("progress").longVal ?: 0L,
            commandType = cmd?.get("commandType").strOrNull,
            clientSeq = cmd?.get("clientSeq").longVal ?: 0L,
            displayList = displayList,
            randomList = randomList
        )
    }

    suspend fun reportDuoSyncListCommand(
        ncmApi: NcmApi,
        roomId: String,
        commandType: String,
        userId: Long,
        version: Long,
        displayList: List<String>,
        randomList: List<String> = displayList
    ): Boolean {
        val playlistParam = buildJsonObject {
            put("commandType", commandType)
            put("version", buildJsonArray {
                add(buildJsonObject {
                    put("userId", userId)
                    put("version", version)
                })
            })
            put("anchorSongId", "")
            put("anchorPosition", -1)
            put("randomList", buildJsonArray { randomList.forEach { add(it) } })
            put("displayList", buildJsonArray { displayList.forEach { add(it) } })
        }.toString()
        val payload = buildJsonObject {
            put("roomId", roomId)
            put("playlistParam", playlistParam)
        }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_SYNC_LIST_COMMAND,
            NeteaseEndpoints.PATH_EAPI_LT_SYNC_LIST_COMMAND,
            payload
        ) ?: return false
        return (json["code"].intVal ?: -1) == 200
    }

    // ════════════════════════════════════════════════════════════════════════════
    // 2. 私信收件箱邀请发现（type: 23 卡片 + 双重 decodeURIComponent）
    // ════════════════════════════════════════════════════════════════════════════

    suspend fun fetchPendingInviteFromInbox(
        ncmApi: NcmApi,
        selfUserId: Long,
        maxAgeMs: Long = 10 * 60_000L
    ): PendingListenInvite? {
        val usersPayload = buildJsonObject {
            put("limit", 8)
            put("offset", 0)
            put("total", true)
        }
        val usersJson = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_MSG_PRIVATE_USERS,
            NeteaseEndpoints.PATH_EAPI_MSG_PRIVATE_USERS,
            usersPayload
        ) ?: return null

        val now = System.currentTimeMillis()
        val msgs = usersJson["msgs"].arrOrNull ?: return null
        for (item in msgs) {
            val obj = item.objOrNull ?: continue
            val lastMsgTime = obj["lastMsgTime"].longVal ?: 0L
            if (lastMsgTime > 0L && (now - lastMsgTime) > maxAgeMs) continue

            val fromUser = obj["fromUser"].objOrNull
            val fromUid = fromUser?.get("userId").longVal ?: 0L
            if (fromUid <= 0L || fromUid == selfUserId) continue
            val fromName = fromUser?.get("nickname").strOrNull?.ifBlank { "网易云好友" } ?: "网易云好友"
            val fromAvatar = fromUser?.get("avatarUrl").strOrNull

            // 先直接从会话最后一条消息尝试解析
            val lastMsgStr = obj["lastMsg"].strOrNull
            parseInboxInviteMessage(lastMsgStr, fromUid, fromName, fromAvatar, lastMsgTime)?.let {
                return it
            }

            // 再查该好友最近几条私信历史，防止后续文字消息把邀请卡片顶掉
            val histPayload = buildJsonObject {
                put("userId", fromUid)
                put("limit", 5)
                put("time", 0)
                put("total", true)
            }
            val histJson = postEapiJson(
                ncmApi,
                NeteaseEndpoints.URL_EAPI_MSG_PRIVATE_HISTORY,
                NeteaseEndpoints.PATH_EAPI_MSG_PRIVATE_HISTORY,
                histPayload
            ) ?: continue
            val histMsgs = histJson["msgs"].arrOrNull ?: continue
            for (h in histMsgs) {
                val hObj = h.objOrNull ?: continue
                val msgTime = hObj["time"].longVal ?: 0L
                if (msgTime > 0L && (now - msgTime) > maxAgeMs) continue
                val msgStr = hObj["msg"].strOrNull
                parseInboxInviteMessage(msgStr, fromUid, fromName, fromAvatar, msgTime)?.let {
                    return it
                }
            }
        }
        return null
    }

    internal fun parseInboxInviteMessage(
        rawMsgJson: String?,
        senderUid: Long,
        senderName: String,
        senderAvatar: String?,
        msgTimeMs: Long
    ): PendingListenInvite? {
        if (rawMsgJson.isNullOrBlank()) return null
        val msgObj = runCatching { lenientJson.parseToJsonElement(rawMsgJson).objOrNull }.getOrNull()
            ?: return null
        val generalMsg = msgObj["generalMsg"].objOrNull
        val nativeUrl = generalMsg?.get("nativeUrl").strOrNull
            ?: msgObj["msg"].strOrNull
            ?: return null
        if (!nativeUrl.contains("listenTogether", ignoreCase = true) &&
            !nativeUrl.contains("listen-together", ignoreCase = true)
        ) {
            return null
        }
        val parsed = ListenTogetherLinkParser.parseInviteOrRoomInput(
            rawInput = nativeUrl,
            fallbackKind = ListenTogetherRoomKind.DUO,
            fallbackInviterId = senderUid.toString()
        ) ?: return null
        return PendingListenInvite(
            roomId = parsed.roomId,
            inviterId = parsed.inviterId ?: senderUid.toString(),
            inviterName = senderName,
            inviterAvatarUrl = senderAvatar,
            kind = parsed.kind,
            receivedAtMs = msgTimeMs
        )
    }

    // ════════════════════════════════════════════════════════════════════════════
    // 3. 多人一起听（Multi / 音乐派对）核心接口
    // ════════════════════════════════════════════════════════════════════════════

    suspend fun previewMultiInvite(
        ncmApi: NcmApi,
        roomId: String,
        inviterUid: String
    ): MultiApiResult<String> {
        val payload = buildJsonObject {
            put("roomId", roomId)
            put("inviterUid", inviterUid.ifBlank { "0" })
        }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_MULTI_LANDING,
            NeteaseEndpoints.PATH_EAPI_LT_MULTI_LANDING,
            payload
        ) ?: return MultiApiResult(-1, false, message = "网络请求失败")
        val code = json["code"].intVal ?: -1
        val status = json["data"].objOrNull?.get("roomStatus").strOrNull ?: ""
        return MultiApiResult(
            code = code,
            success = code == 200 && status.equals("AVAILABLE", ignoreCase = true),
            data = status,
            message = if (status.equals("EXPIRED", ignoreCase = true)) "邀请已失效" else json["message"].strOrNull
        )
    }

    suspend fun createMultiRoom(
        ncmApi: NcmApi,
        visibility: MultiRoomVisibility,
        songId: String
    ): MultiApiResult<MultiRoomSnapshot> {
        val payload = buildJsonObject {
            put("type", visibility.apiType)
            put("songId", songId)
            put("groupIds", "[]")
            put("inviteUids", "[]")
        }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_MULTI_ROOM_CREATE,
            NeteaseEndpoints.PATH_EAPI_LT_MULTI_ROOM_CREATE,
            payload
        ) ?: return MultiApiResult(-1, false, message = "网络请求失败")
        return parseMultiSnapshotResponse(json, "创建多人房间失败")
    }

    suspend fun startMultiMatch(
        ncmApi: NcmApi,
        songId: String
    ): MultiApiResult<Long> {
        val token = fetchCheckTokenV3(ncmApi)
            ?: return MultiApiResult(-1, false, message = "未能获取安全校验凭据")
        val payload = buildJsonObject {
            put("songId", songId)
            put("checkToken", token)
        }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_MULTI_MATCH,
            NeteaseEndpoints.PATH_EAPI_LT_MULTI_MATCH,
            payload
        ) ?: return MultiApiResult(-1, false, message = "网络请求失败")
        val code = json["code"].intVal ?: -1
        val data = json["data"].objOrNull
        val ok = code == 200 && data?.get("success").boolVal == true
        val startMs = data?.get("startMatchTimeMills").longVal ?: System.currentTimeMillis()
        val msg = data?.get("failedMessage").strOrNull
            ?: data?.get("failedMsg").strOrNull
            ?: json["message"].strOrNull
        return MultiApiResult(code = code, success = ok, data = startMs, message = msg)
    }

    suspend fun cancelMultiMatch(ncmApi: NcmApi): Boolean {
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_MULTI_MATCH_CANCEL,
            NeteaseEndpoints.PATH_EAPI_LT_MULTI_MATCH_CANCEL,
            buildJsonObject {}
        ) ?: return false
        return (json["code"].intVal ?: -1) == 200
    }

    suspend fun ackJoinMultiRoom(
        ncmApi: NcmApi,
        roomId: String,
        inviterUid: String = "0"
    ): MultiApiResult<MultiRoomSnapshot> {
        val token = fetchCheckTokenV3(ncmApi)
            ?: return MultiApiResult(-1, false, message = "未能获取安全校验凭据")
        val payload = buildJsonObject {
            put("roomId", roomId)
            put("inviterUid", inviterUid.ifBlank { "0" })
            put("agree", true)
            put("checkToken", token)
        }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_MULTI_MATCH_ACK,
            NeteaseEndpoints.PATH_EAPI_LT_MULTI_MATCH_ACK,
            payload
        ) ?: return MultiApiResult(-1, false, message = "网络请求失败")
        return parseMultiSnapshotResponse(json, "加入多人房间失败")
    }

    suspend fun getMultiRoomStatus(ncmApi: NcmApi): MultiApiResult<MultiRoomSnapshot> {
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_MULTI_STATUS_GET,
            NeteaseEndpoints.PATH_EAPI_LT_MULTI_STATUS_GET,
            buildJsonObject {}
        ) ?: return MultiApiResult(-1, false, message = "网络请求失败")
        val code = json["code"].intVal ?: -1
        val data = json["data"].objOrNull
        val snap = parseMultiRoomSnapshot(data?.get("multiLtRoomSnapshot").objOrNull)
        val ok = code == 200 && snap != null
        return MultiApiResult(code = code, success = ok, data = snap, message = json["message"].strOrNull)
    }

    suspend fun sendMultiHeartbeat(ncmApi: NcmApi, roomId: String): MultiApiResult<MultiRoomSnapshot> {
        val payload = buildJsonObject { put("roomId", roomId) }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_MULTI_HEARTBEAT,
            NeteaseEndpoints.PATH_EAPI_LT_MULTI_HEARTBEAT,
            payload
        ) ?: return MultiApiResult(-1, false, message = "网络请求失败")
        val code = json["code"].intVal ?: -1
        if (code == 488) {
            return MultiApiResult(code = 488, success = false, message = "房间已结束")
        }
        val data = json["data"].objOrNull
        val hbDuration = (data?.get("heartBeatDuration").intVal ?: 5).coerceIn(3, 15)
        val playInfo = data?.get("roomPlaySongInfo").objOrNull
        val snap = parsePlaybackToSnapshot(roomId, playInfo, hbDuration)
        return MultiApiResult(code = code, success = code == 200, data = snap, message = json["message"].strOrNull)
    }

    suspend fun exitMultiRoom(
        ncmApi: NcmApi,
        roomId: String,
        exitType: String = "NORMAL_END"
    ): Boolean {
        val payload = buildJsonObject {
            put("roomId", roomId)
            put("exitType", exitType)
        }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_MULTI_EXIT,
            NeteaseEndpoints.PATH_EAPI_LT_MULTI_EXIT,
            payload
        ) ?: return false
        return (json["code"].intVal ?: -1) == 200 && json["data"].objOrNull?.get("success").boolVal != false
    }

    suspend fun getMultiRoomUsers(ncmApi: NcmApi, roomId: String): List<RoomMemberBrief> {
        val payload = buildJsonObject { put("roomId", roomId) }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_MULTI_USER_LIST,
            NeteaseEndpoints.PATH_EAPI_LT_MULTI_USER_LIST,
            payload
        ) ?: return emptyList()
        val list = json["data"].objOrNull?.get("multiLtRoomUserDTOList").arrOrNull ?: return emptyList()
        return list.mapNotNull { elem ->
            val obj = elem.objOrNull ?: return@mapNotNull null
            if (obj["leave"].boolVal == true) return@mapNotNull null
            val uid = obj["userId"].longVal ?: return@mapNotNull null
            RoomMemberBrief(
                userId = uid,
                nickname = obj["nickname"].strOrNull?.ifBlank { "听友" } ?: "听友",
                avatarUrl = obj["avatarUrl"].strOrNull
            )
        }
    }

    suspend fun getMultiWaitSongList(
        ncmApi: NcmApi,
        roomId: String,
        selfUserId: Long
    ): List<MultiQueueTrack> {
        val pageJson = buildJsonObject {
            put("size", 20)
            put("cursor", "")
        }.toString()
        val payload = buildJsonObject {
            put("roomId", roomId)
            put("page", pageJson)
        }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_MULTI_WAIT_LIST,
            NeteaseEndpoints.PATH_EAPI_LT_MULTI_WAIT_LIST,
            payload
        ) ?: return emptyList()
        val list = json["data"].objOrNull?.get("songLists").arrOrNull ?: return emptyList()
        return list.mapNotNull { elem ->
            val obj = elem.objOrNull ?: return@mapNotNull null
            val songInfo = obj["songInfo"].objOrNull ?: obj
            val songData = obj["songData"].objOrNull ?: songInfo["songData"].objOrNull
            val songId = songInfo["songId"].strOrNull
                ?: songData?.get("id").strOrNull
                ?: return@mapNotNull null
            val bizId = songInfo["bizId"].strOrNull ?: songInfo["songBizId"].strOrNull ?: "0"
            val title = songData?.get("name").strOrNull
                ?: songInfo["songName"].strOrNull
                ?: "歌曲 $songId"
            val artist = songData?.get("ar").arrOrNull
                ?.mapNotNull { it.objOrNull?.get("name").strOrNull }
                ?.joinToString(" / ")
                ?.takeIf { it.isNotBlank() }
                ?: songData?.get("artists").arrOrNull
                    ?.mapNotNull { it.objOrNull?.get("name").strOrNull }
                    ?.joinToString(" / ")
                ?: ""
            val recUser = obj["userInfo"].objOrNull ?: obj["recommender"].objOrNull
            val recUid = recUser?.get("userId").longVal ?: songInfo["userId"].longVal ?: 0L
            val recName = recUser?.get("nickname").strOrNull ?: ""
            MultiQueueTrack(
                songId = songId,
                bizId = bizId,
                title = title,
                artist = artist,
                recommenderName = recName,
                recommenderUserId = recUid,
                isMine = selfUserId > 0L && recUid == selfUserId
            )
        }
    }

    suspend fun operateMultiSong(
        ncmApi: NcmApi,
        roomId: String,
        songId: String,
        bizId: String,
        operate: MultiSongOperate
    ): MultiApiResult<Unit> {
        val payload = buildJsonObject {
            put("roomId", roomId)
            put("songId", songId)
            put("bizId", bizId.ifBlank { "0" })
            put("operate", operate.code)
        }
        val json = postEapiJson(
            ncmApi,
            NeteaseEndpoints.URL_EAPI_LT_MULTI_SONG_OPERATE,
            NeteaseEndpoints.PATH_EAPI_LT_MULTI_SONG_OPERATE,
            payload
        ) ?: return MultiApiResult(-1, false, message = "网络请求失败")
        val code = json["code"].intVal ?: -1
        val data = json["data"].objOrNull
        val failedCode = data?.get("failedCode").intVal ?: 0
        val resultFlag = data?.get("result").boolVal
        val failedMsg = data?.get("failedMsg").strOrNull ?: json["message"].strOrNull
        val ok = code == 200 && resultFlag != false && (failedCode == 0 || resultFlag == true)
        return MultiApiResult(
            code = code,
            success = ok,
            data = if (ok) Unit else null,
            failedCode = failedCode,
            message = failedMsg
        )
    }

    // ════════════════════════════════════════════════════════════════════════════
    // 内部 JSON 解析辅助
    // ════════════════════════════════════════════════════════════════════════════

    private fun parseDuoRoomUsers(roomInfo: JsonObject?): List<RoomMemberBrief> {
        if (roomInfo == null) return emptyList()
        val arr = roomInfo["roomUsers"].arrOrNull ?: return emptyList()
        return arr.mapNotNull { elem ->
            val obj = elem.objOrNull ?: return@mapNotNull null
            val uid = obj["userId"].longVal ?: return@mapNotNull null
            RoomMemberBrief(
                userId = uid,
                nickname = obj["nickname"].strOrNull?.ifBlank { "好友" } ?: "好友",
                avatarUrl = obj["avatarUrl"].strOrNull
            )
        }
    }

    private fun parseMultiSnapshotResponse(
        json: JsonObject,
        fallbackMsg: String
    ): MultiApiResult<MultiRoomSnapshot> {
        val code = json["code"].intVal ?: -1
        val data = json["data"].objOrNull
        val ok = code == 200 && data?.get("success").boolVal == true
        val snap = parseMultiRoomSnapshot(data?.get("multiLtRoomSnapshot").objOrNull)
        val msg = data?.get("failedMessage").strOrNull
            ?: data?.get("failedMsg").strOrNull
            ?: data?.get("failedType").strOrNull
            ?: json["message"].strOrNull
            ?: fallbackMsg
        return MultiApiResult(
            code = code,
            success = ok && snap != null,
            data = snap,
            message = msg
        )
    }

    private fun parseMultiRoomSnapshot(snap: JsonObject?): MultiRoomSnapshot? {
        if (snap == null) return null
        val roomInfo = snap["multiRoomInfoDTO"].objOrNull
        val roomId = roomInfo?.get("roomId").strOrNull
            ?: snap["roomId"].strOrNull
            ?: return null
        val chatRoomId = roomInfo?.get("chatRoomId").strOrNull
        val bizType = roomInfo?.get("roomBizType").intVal ?: 2
        val userAgg = snap["multiLtRoomUserAgg"].objOrNull
        val onlineNums = userAgg?.get("onlineNums").intVal ?: 0
        val members = userAgg?.get("onlineUserInfos").arrOrNull?.mapNotNull { elem ->
            val obj = elem.objOrNull ?: return@mapNotNull null
            val uid = obj["userId"].longVal ?: obj["uid"].longVal ?: return@mapNotNull null
            RoomMemberBrief(
                userId = uid,
                nickname = obj["nickname"].strOrNull?.ifBlank { "听友" } ?: "听友",
                avatarUrl = obj["avatarUrl"].strOrNull
            )
        } ?: emptyList()

        val playInfo = snap["roomPlaySongInfo"].objOrNull
        val playback = parsePlaybackToSnapshot(roomId, playInfo, 5)
        return playback.copy(
            chatRoomId = chatRoomId,
            roomBizType = bizType,
            onlineNums = if (onlineNums > 0) onlineNums else members.size,
            members = members
        )
    }

    private fun parsePlaybackToSnapshot(
        roomId: String,
        playInfo: JsonObject?,
        heartBeatDurationSec: Int
    ): MultiRoomSnapshot {
        val playSong = playInfo?.get("playSong").objOrNull ?: playInfo
        val songId = playSong?.get("songId").strOrNull
            ?: playSong?.get("songData").objOrNull?.get("id").strOrNull
        val songBizId = playSong?.get("songBizId").strOrNull ?: playSong?.get("bizId").strOrNull
        val playedTimeMs = playInfo?.get("playedTime").longVal
            ?: playSong?.get("playedTime").longVal ?: 0L
        val songDurationMs = playInfo?.get("songDuration").longVal
            ?: playSong?.get("songDuration").longVal ?: 0L
        val recName = playSong?.get("recommender").objOrNull?.get("nickname").strOrNull
            ?: playSong?.get("userInfo").objOrNull?.get("nickname").strOrNull
        return MultiRoomSnapshot(
            roomId = roomId,
            currentSongId = songId?.takeIf { it.isNotBlank() && it != "0" },
            currentSongBizId = songBizId?.takeIf { it.isNotBlank() },
            playedTimeMs = playedTimeMs.coerceAtLeast(0L),
            songDurationMs = songDurationMs.coerceAtLeast(0L),
            recommenderName = recName?.takeIf { it.isNotBlank() },
            heartBeatDurationSec = heartBeatDurationSec
        )
    }
}
