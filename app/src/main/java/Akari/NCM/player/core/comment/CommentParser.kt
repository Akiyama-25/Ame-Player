package Akari.NCM.player.core.comment

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Pure Kotlin parser for NetEase Comments v2, Floor Replies, and Write Action responses.
 */
internal object CommentParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val JsonElement?.objOrNull: JsonObject? get() = this as? JsonObject
    private val JsonElement?.arrOrNull: JsonArray? get() = this as? JsonArray
    private fun JsonObject.str(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    fun parseCommentsV2(
        raw: String,
        sortType: CommentSortType,
        currentUserId: Long = 0L,
        previousCursor: String? = null
    ): CommentPageResult {
        val root = json.parseToJsonElement(raw).objOrNull
            ?: throw IllegalStateException("评论响应格式无效")
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 200) {
            throw IllegalStateException(extractErrorMessage(root, code, "获取评论失败"))
        }
        val data = root["data"].objOrNull ?: return CommentPageResult(sortType = sortType)
        val rawComments = data["comments"].arrOrNull
        val items = rawComments?.mapNotNull { el ->
            parseSingleComment(el.objOrNull, currentUserId, filterAi = true)
        }.orEmpty()
        val totalCount = data["totalCount"]?.jsonPrimitive?.intOrNull ?: items.size
        val rawHasMore = data["hasMore"]?.jsonPrimitive?.booleanOrNull ?: false
        val nextCursor = data["cursor"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

        // Pagination stall guard: never allow infinite spinning when server stops advancing
        val safeHasMore = computeSafeHasMore(
            rawHasMore = rawHasMore,
            returnedCount = rawComments?.size ?: 0,
            sortType = sortType,
            previousCursor = previousCursor,
            nextCursor = nextCursor
        )
        return CommentPageResult(
            comments = items,
            totalCount = totalCount,
            hasMore = safeHasMore,
            nextCursor = nextCursor,
            sortType = sortType
        )
    }

    internal fun computeSafeHasMore(
        rawHasMore: Boolean,
        returnedCount: Int,
        sortType: CommentSortType,
        previousCursor: String?,
        nextCursor: String?
    ): Boolean {
        if (!rawHasMore || returnedCount <= 0) return false
        if (sortType == CommentSortType.LATEST) {
            if (nextCursor.isNullOrBlank()) return false
            if (!previousCursor.isNullOrBlank() && previousCursor != "0" && nextCursor == previousCursor) {
                return false
            }
        }
        return true
    }

    fun parseFloorComments(
        raw: String,
        currentUserId: Long = 0L,
        previousTime: Long = -1L
    ): FloorCommentPageResult {
        val root = json.parseToJsonElement(raw).objOrNull
            ?: throw IllegalStateException("楼层评论响应格式无效")
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 200) {
            throw IllegalStateException(extractErrorMessage(root, code, "获取楼层回复失败"))
        }
        val data = root["data"].objOrNull ?: return FloorCommentPageResult()
        val owner = parseSingleComment(data["ownerComment"].objOrNull, currentUserId, filterAi = false)
        val comments = data["comments"].arrOrNull?.mapNotNull { el ->
            parseSingleComment(el.objOrNull, currentUserId, filterAi = false)
        }.orEmpty()
        val totalCount = data["totalCount"]?.jsonPrimitive?.intOrNull ?: comments.size
        val rawHasMore = data["hasMore"]?.jsonPrimitive?.booleanOrNull ?: false
        val nextTime = data["time"]?.jsonPrimitive?.longOrNull
            ?: comments.lastOrNull()?.timeMs
            ?: -1L
        val safeHasMore = rawHasMore && comments.isNotEmpty() && nextTime > 0L && nextTime != previousTime
        return FloorCommentPageResult(
            ownerComment = owner,
            comments = comments,
            totalCount = totalCount,
            hasMore = safeHasMore,
            nextTime = nextTime
        )
    }

    fun parseActionResponse(
        raw: String,
        currentUserId: Long = 0L,
        defaultError: String = "操作失败"
    ): Result<SongCommentItem?> {
        return try {
            val root = json.parseToJsonElement(raw).objOrNull
                ?: return Result.failure(IllegalStateException("服务端响应格式异常"))
            val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
            if (code != 200) {
                return Result.failure(IllegalStateException(extractErrorMessage(root, code, defaultError)))
            }
            val commentObj = root["comment"].objOrNull
                ?: root["data"].objOrNull?.get("comment").objOrNull
            val parsed = parseSingleComment(commentObj, currentUserId, filterAi = false)
            Result.success(parsed)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal fun extractErrorMessage(root: JsonObject, code: Int, fallback: String): String {
        val msg = root.str("message")
            ?: root.str("msg")
            ?: root["data"].objOrNull?.str("message")
            ?: root["data"].objOrNull?.str("msg")
        if (!msg.isNullOrBlank()) return msg
        return when (code) {
            301 -> "请先登录网易云账号"
            405 -> "操作过于频繁，请稍后再试"
            -460 -> "请求触发风控限制，请稍后重试"
            404 -> "评论不存在或已被删除"
            else -> "$fallback (code=$code)"
        }
    }

    private fun parseSingleComment(
        obj: JsonObject?,
        currentUserId: Long,
        filterAi: Boolean
    ): SongCommentItem? {
        if (obj == null) return null
        // Official AI comment banners sometimes appear at top of Recommend list and are not real comments
        if (filterAi) {
            val aiLabel = obj["aiCommentLabel"]?.jsonPrimitive?.contentOrNull
                ?: obj["extInfo"].objOrNull?.str("aiCommentLabel")
            if (!aiLabel.isNullOrBlank()) return null
        }
        val commentId = obj["commentId"]?.jsonPrimitive?.longOrNull ?: return null
        val content = obj["content"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val userObj = obj["user"].objOrNull
        val userId = userObj?.get("userId")?.jsonPrimitive?.longOrNull ?: 0L
        val nickname = userObj?.str("nickname") ?: "网易云用户"
        val avatarUrl = userObj?.str("avatarUrl")?.replace("http://", "https://")
        val vipType = userObj?.get("vipType")?.jsonPrimitive?.intOrNull ?: 0

        val ipLoc = obj["ipLocation"].objOrNull?.str("location")
        val replyCount = obj["showFloorComment"].objOrNull?.get("replyCount")?.jsonPrimitive?.intOrNull
            ?: obj["replyCount"]?.jsonPrimitive?.intOrNull
            ?: 0

        val beReplied = obj["beReplied"].arrOrNull?.mapNotNull { rEl ->
            val rObj = rEl.objOrNull ?: return@mapNotNull null
            val rId = rObj["beRepliedCommentId"]?.jsonPrimitive?.longOrNull ?: 0L
            val rUser = rObj["user"].objOrNull?.str("nickname").orEmpty()
            val rStatus = rObj["status"]?.jsonPrimitive?.intOrNull ?: 0
            val rContent = rObj["content"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val deleted = rStatus < 0 || rContent.isBlank()
            CommentRepliedRef(
                commentId = rId,
                nickname = rUser,
                content = if (deleted) "该评论已删除" else rContent,
                isDeleted = deleted
            )
        }.orEmpty()

        val imageUrls = extractImageUrls(obj)

        return SongCommentItem(
            commentId = commentId,
            content = content,
            timeMs = obj["time"]?.jsonPrimitive?.longOrNull ?: 0L,
            timeStr = obj.str("timeStr").orEmpty(),
            likedCount = obj["likedCount"]?.jsonPrimitive?.intOrNull ?: 0,
            liked = obj["liked"]?.jsonPrimitive?.booleanOrNull ?: false,
            user = CommentUser(
                userId = userId,
                nickname = nickname,
                avatarUrl = avatarUrl,
                vipType = vipType
            ),
            ipLocation = ipLoc,
            replyCount = replyCount,
            beReplied = beReplied,
            imageUrls = imageUrls,
            isOwner = currentUserId > 0L && userId == currentUserId
        )
    }

    private fun extractImageUrls(obj: JsonObject): List<String> {
        val urls = LinkedHashSet<String>()
        // expressionUrl (sticker/emoji image)
        obj.str("expressionUrl")?.replace("http://", "https://")?.let { urls.add(it) }
        // contentResource / images arrays used by NetEase photo comments
        obj["images"].arrOrNull?.forEach { el ->
            val imgObj = el.objOrNull
            val u = imgObj?.str("originUrl")
                ?: imgObj?.str("url")
                ?: imgObj?.str("squareUrl")
            if (!u.isNullOrBlank()) urls.add(u.replace("http://", "https://"))
        }
        return urls.toList()
    }
}
