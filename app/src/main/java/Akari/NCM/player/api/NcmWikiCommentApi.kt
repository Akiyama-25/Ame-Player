package Akari.NCM.player.api

import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.comment.CommentHelpers
import Akari.NCM.player.core.comment.CommentPageResult
import Akari.NCM.player.core.comment.CommentParser
import Akari.NCM.player.core.comment.CommentSortType
import Akari.NCM.player.core.comment.FloorCommentPageResult
import Akari.NCM.player.core.comment.SongCommentItem
import Akari.NCM.player.core.wiki.SongWikiData
import Akari.NCM.player.core.wiki.SongWikiParser
import Akari.NCM.player.core.wiki.SongWikiResult
import Akari.NCM.player.data.UserSessionManager
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Collections

/**
 * Song Encyclopedia (Wiki) & Comment API facade.
 * Reuses [NcmApi]'s [NeteaseDirectClient] (WeAPI / EAPI / XEAPI) with proxy fallback when configured.
 */
object NcmWikiCommentApi {
    private const val TAG = "NcmWikiCommentApi"
    private const val MAX_WIKI_CACHE_SIZE = 48

    private val wikiCache: MutableMap<String, SongWikiData> = Collections.synchronizedMap(
        object : LinkedHashMap<String, SongWikiData>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SongWikiData>?): Boolean {
                return size > MAX_WIKI_CACHE_SIZE
            }
        }
    )

    private fun extractCsrfToken(ncmApi: NcmApi): String {
        val raw = ncmApi.sessionManager?.getCookie().orEmpty()
        val cleaned = UserSessionManager.cleanCookieString(raw)
        return Regex("(?:^|;\\s*)__csrf=([^;]+)").find(cleaned)?.groupValues?.getOrNull(1).orEmpty()
    }

    private fun withCsrfQuery(url: String, csrf: String): String =
        if (csrf.isNotBlank()) "$url?csrf_token=$csrf" else url

    private fun currentUserId(ncmApi: NcmApi): Long =
        ncmApi.sessionManager?.getUserProfile()?.userId ?: 0L

    private fun sessionCacheKey(ncmApi: NcmApi, songId: Long): String {
        val uid = currentUserId(ncmApi)
        val logged = ncmApi.sessionManager?.isLoggedIn() == true
        return "${if (logged) uid else -1L}:$songId"
    }

    fun clearWikiCache() {
        wikiCache.clear()
    }

    // ════════════════════════════════════════════════════════════════════════════
    // 1. 歌曲百科 (Song Encyclopedia / Wiki)
    // ════════════════════════════════════════════════════════════════════════════

    suspend fun getSongWiki(
        ncmApi: NcmApi,
        songId: Long,
        fallbackTitle: String = "",
        fallbackArtist: String = "",
        fallbackAlbum: String = "",
        fallbackCoverUrl: String? = null,
        forceRefresh: Boolean = false
    ): SongWikiResult = withContext(Dispatchers.IO) {
        if (songId <= 0L) return@withContext SongWikiResult.NotAvailable
        val cacheKey = sessionCacheKey(ncmApi, songId)
        if (!forceRefresh) {
            wikiCache[cacheKey]?.let { return@withContext SongWikiResult.Success(it) }
        }

        try {
            coroutineScope {
                val summaryDeferred = async {
                    if (ncmApi.isDirectMode) {
                        val payload = buildJsonObject { put("songId", songId) }.toString()
                        val (body, _) = ncmApi.directClient.postWeapi(
                            ncmApi.client,
                            NeteaseEndpoints.URL_WEAPI_SONG_WIKI_SUMMARY,
                            payload
                        )
                        body
                    } else {
                        val base = ncmApi.sessionManager?.getApiBaseUrl().orEmpty()
                        ncmApi.client.get("$base/song/wiki/summary") {
                            parameter("id", songId)
                        }.bodyAsText()
                    }
                }

                val creatorsDeferred = async {
                    runCatching {
                        if (ncmApi.isDirectMode) {
                            val payload = buildJsonObject { put("songId", songId) }.toString()
                            val (body, _) = ncmApi.directClient.postWeapi(
                                ncmApi.client,
                                NeteaseEndpoints.URL_WEAPI_SONG_CREATORS,
                                payload
                            )
                            SongWikiParser.parseCreators(body)
                        } else {
                            emptyList()
                        }
                    }.getOrElse { e ->
                        if (e is CancellationException) throw e
                        emptyList()
                    }
                }

                val extraDetailDeferred = async {
                    runCatching {
                        if (ncmApi.isDirectMode) {
                            val payload = buildJsonObject {
                                put("c", "[{\"id\":$songId}]")
                            }.toString()
                            val body = ncmApi.directClient.postEapi(
                                ncmApi.client,
                                NeteaseEndpoints.URL_EAPI_SONG_DETAIL,
                                NeteaseEndpoints.PATH_EAPI_SONG_DETAIL,
                                payload
                            )
                            SongWikiParser.parseSongExtraDetail(body)
                        } else {
                            val base = ncmApi.sessionManager?.getApiBaseUrl().orEmpty()
                            val body = ncmApi.client.get("$base/song/detail") {
                                parameter("ids", songId)
                            }.bodyAsText()
                            SongWikiParser.parseSongExtraDetail(body)
                        }
                    }.getOrElse { e ->
                        if (e is CancellationException) throw e
                        null
                    }
                }

                val chorusDeferred = async {
                    runCatching {
                        if (ncmApi.isDirectMode) {
                            val payload = buildJsonObject { put("ids", "[$songId]") }.toString()
                            val body = ncmApi.directClient.postEapi(
                                ncmApi.client,
                                NeteaseEndpoints.URL_EAPI_SONG_CHORUS,
                                NeteaseEndpoints.PATH_EAPI_SONG_CHORUS,
                                payload
                            )
                            SongWikiParser.parseChorus(body)
                        } else {
                            null
                        }
                    }.getOrElse { e ->
                        if (e is CancellationException) throw e
                        null
                    }
                }

                val summaryRaw = summaryDeferred.await()
                val summary = SongWikiParser.parseWikiBlockPage(summaryRaw)
                val creators = creatorsDeferred.await()
                val extraDetail = extraDetailDeferred.await()
                val chorus = chorusDeferred.await()

                if (summary == null && creators.isEmpty() && extraDetail?.publishTimeMs == null && extraDetail?.albumCompany.isNullOrBlank()) {
                    return@coroutineScope SongWikiResult.NotAvailable
                }

                val data = SongWikiData(
                    songId = songId,
                    title = fallbackTitle,
                    artist = fallbackArtist,
                    album = extraDetail?.albumName?.ifBlank { fallbackAlbum } ?: fallbackAlbum,
                    coverUrl = extraDetail?.coverUrl?.ifBlank { fallbackCoverUrl } ?: fallbackCoverUrl,
                    genres = summary?.genres.orEmpty(),
                    tags = summary?.tags.orEmpty(),
                    language = summary?.language,
                    bpm = summary?.bpm,
                    publishTimeMs = extraDetail?.publishTimeMs,
                    albumCompany = extraDetail?.albumCompany,
                    awards = summary?.awards.orEmpty(),
                    awardTotalText = summary?.awardTotalText,
                    appearances = summary?.appearances.orEmpty(),
                    musicMemory = summary?.musicMemory,
                    creatorRoles = creators,
                    similarSongs = summary?.similarSongs.orEmpty(),
                    relatedPlaylists = summary?.relatedPlaylists.orEmpty(),
                    chorusStartMs = chorus?.first,
                    chorusEndMs = chorus?.second
                )
                wikiCache[cacheKey] = data
                SongWikiResult.Success(data)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "getSongWiki failed for songId=$songId: ${e.message}")
            SongWikiResult.Failed(e.message ?: "获取歌曲百科失败")
        }
    }

    // ════════════════════════════════════════════════════════════════════════════
    // 2. 评论查看 (Read Comments v2 & Floor Replies)
    // ════════════════════════════════════════════════════════════════════════════

    suspend fun getSongComments(
        ncmApi: NcmApi,
        songId: Long,
        sortType: CommentSortType = CommentSortType.RECOMMEND,
        pageNo: Int = 1,
        pageSize: Int = 20,
        previousCursor: String? = null
    ): Result<CommentPageResult> = withContext(Dispatchers.IO) {
        if (songId <= 0L) return@withContext Result.failure(IllegalArgumentException("无效的歌曲 ID"))
        try {
            val threadId = CommentHelpers.songThreadId(songId)
            val requestCursor = sortType.cursorFor(pageNo, pageSize, previousCursor)
            val body = if (ncmApi.isDirectMode) {
                val payload = buildJsonObject {
                    put("threadId", threadId)
                    put("pageNo", pageNo)
                    put("pageSize", pageSize)
                    put("sortType", sortType.wireValue)
                    put("cursor", requestCursor)
                    put("showInner", true)
                }.toString()
                val (respBody, _) = ncmApi.directClient.postWeapi(
                    ncmApi.client,
                    NeteaseEndpoints.URL_WEAPI_COMMENTS_V2,
                    payload
                )
                respBody
            } else {
                val base = ncmApi.sessionManager?.getApiBaseUrl().orEmpty()
                ncmApi.client.get("$base/comment/new") {
                    parameter("id", songId)
                    parameter("type", 0)
                    parameter("pageNo", pageNo)
                    parameter("pageSize", pageSize)
                    parameter("sortType", sortType.wireValue)
                    if (sortType == CommentSortType.LATEST && pageNo > 1 && !previousCursor.isNullOrBlank()) {
                        parameter("cursor", previousCursor)
                    }
                }.bodyAsText()
            }
            Result.success(
                CommentParser.parseCommentsV2(
                    raw = body,
                    sortType = sortType,
                    currentUserId = currentUserId(ncmApi),
                    previousCursor = previousCursor
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "getSongComments failed for songId=$songId: ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun getFloorComments(
        ncmApi: NcmApi,
        songId: Long,
        parentCommentId: Long,
        time: Long = -1L,
        limit: Int = 20
    ): Result<FloorCommentPageResult> = withContext(Dispatchers.IO) {
        if (songId <= 0L || parentCommentId <= 0L) {
            return@withContext Result.failure(IllegalArgumentException("无效的评论参数"))
        }
        try {
            val threadId = CommentHelpers.songThreadId(songId)
            val body = if (ncmApi.isDirectMode) {
                val payload = buildJsonObject {
                    put("parentCommentId", parentCommentId)
                    put("threadId", threadId)
                    put("time", time)
                    put("limit", limit)
                }.toString()
                val (respBody, _) = ncmApi.directClient.postWeapi(
                    ncmApi.client,
                    NeteaseEndpoints.URL_WEAPI_COMMENT_FLOOR,
                    payload
                )
                respBody
            } else {
                val base = ncmApi.sessionManager?.getApiBaseUrl().orEmpty()
                ncmApi.client.get("$base/comment/floor") {
                    parameter("parentCommentId", parentCommentId)
                    parameter("id", songId)
                    parameter("type", 0)
                    parameter("limit", limit)
                    if (time > 0L) parameter("time", time)
                }.bodyAsText()
            }
            Result.success(
                CommentParser.parseFloorComments(
                    raw = body,
                    currentUserId = currentUserId(ncmApi),
                    previousTime = time
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "getFloorComments failed: ${e.message}")
            Result.failure(e)
        }
    }

    // ════════════════════════════════════════════════════════════════════════════
    // 3. 评论写操作：点赞 / 发表 / 回复 / 删除
    // ════════════════════════════════════════════════════════════════════════════

    suspend fun likeComment(
        ncmApi: NcmApi,
        songId: Long,
        commentId: Long,
        like: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (ncmApi.sessionManager?.isLoggedIn() != true) {
            return@withContext Result.failure(IllegalStateException("请先登录网易云账号"))
        }
        try {
            val threadId = CommentHelpers.songThreadId(songId)
            val body = if (ncmApi.isDirectMode) {
                val csrf = extractCsrfToken(ncmApi)
                val weapiUrl = withCsrfQuery(
                    if (like) NeteaseEndpoints.URL_WEAPI_COMMENT_LIKE else NeteaseEndpoints.URL_WEAPI_COMMENT_UNLIKE,
                    csrf
                )
                val payload = buildJsonObject {
                    put("threadId", threadId)
                    put("commentId", commentId)
                    if (csrf.isNotBlank()) put("csrf_token", csrf)
                }.toString()
                val (weapiBody, _) = ncmApi.directClient.postWeapi(ncmApi.client, weapiUrl, payload)
                val weapiCode = runCatching {
                    (Json.parseToJsonElement(weapiBody) as? JsonObject)?.get("code")?.jsonPrimitive?.intOrNull
                }.getOrNull()
                if (weapiCode == 200) {
                    weapiBody
                } else if (weapiCode == -460 || weapiCode == 405 || weapiCode == 403 || weapiCode == null) {
                    // Fallback to XEAPI if Web API hit anti-cheat risk control
                    val xeapiUrl = if (like) NeteaseEndpoints.URL_XEAPI_COMMENT_LIKE else NeteaseEndpoints.URL_XEAPI_COMMENT_UNLIKE
                    runCatching {
                        ncmApi.directClient.postXeapi(
                            client = ncmApi.client,
                            url = xeapiUrl,
                            formParams = linkedMapOf(
                                "threadId" to threadId,
                                "commentId" to commentId.toString()
                            )
                        )
                    }.getOrDefault(weapiBody)
                } else {
                    weapiBody
                }
            } else {
                val base = ncmApi.sessionManager?.getApiBaseUrl().orEmpty()
                ncmApi.client.get("$base/comment/like") {
                    parameter("id", songId)
                    parameter("cid", commentId)
                    parameter("t", if (like) 1 else 0)
                    parameter("type", 0)
                    parameter("timestamp", System.currentTimeMillis())
                }.bodyAsText()
            }
            CommentParser.parseActionResponse(
                raw = body,
                currentUserId = currentUserId(ncmApi),
                defaultError = if (like) "点赞失败" else "取消点赞失败"
            ).map { Unit }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "likeComment failed: ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun addComment(
        ncmApi: NcmApi,
        songId: Long,
        content: String
    ): Result<SongCommentItem?> = withContext(Dispatchers.IO) {
        if (ncmApi.sessionManager?.isLoggedIn() != true) {
            return@withContext Result.failure(IllegalStateException("请先登录网易云账号"))
        }
        val trimmed = content.trim()
        if (trimmed.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("评论内容不能为空"))
        }
        if (trimmed.length > CommentHelpers.MAX_COMMENT_LENGTH) {
            return@withContext Result.failure(IllegalArgumentException("评论最多 ${CommentHelpers.MAX_COMMENT_LENGTH} 字"))
        }
        try {
            val threadId = CommentHelpers.songThreadId(songId)
            val body = if (ncmApi.isDirectMode) {
                ncmApi.directClient.postXeapi(
                    client = ncmApi.client,
                    url = NeteaseEndpoints.URL_XEAPI_COMMENT_ADD,
                    formParams = linkedMapOf(
                        "threadId" to threadId,
                        "content" to trimmed,
                        "resourceType" to "0",
                        "expressionPicId" to "-1",
                        "bubbleId" to "-1"
                    )
                )
            } else {
                val base = ncmApi.sessionManager?.getApiBaseUrl().orEmpty()
                ncmApi.client.get("$base/comment") {
                    parameter("t", 1)
                    parameter("type", 0)
                    parameter("id", songId)
                    parameter("content", trimmed)
                    parameter("timestamp", System.currentTimeMillis())
                }.bodyAsText()
            }
            CommentParser.parseActionResponse(
                raw = body,
                currentUserId = currentUserId(ncmApi),
                defaultError = "发表评论失败"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "addComment failed: ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun replyComment(
        ncmApi: NcmApi,
        songId: Long,
        parentCommentId: Long,
        content: String
    ): Result<SongCommentItem?> = withContext(Dispatchers.IO) {
        if (ncmApi.sessionManager?.isLoggedIn() != true) {
            return@withContext Result.failure(IllegalStateException("请先登录网易云账号"))
        }
        val trimmed = content.trim()
        if (trimmed.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("回复内容不能为空"))
        }
        if (trimmed.length > CommentHelpers.MAX_COMMENT_LENGTH) {
            return@withContext Result.failure(IllegalArgumentException("回复最多 ${CommentHelpers.MAX_COMMENT_LENGTH} 字"))
        }
        try {
            val threadId = CommentHelpers.songThreadId(songId)
            val body = if (ncmApi.isDirectMode) {
                ncmApi.directClient.postXeapi(
                    client = ncmApi.client,
                    url = NeteaseEndpoints.URL_XEAPI_COMMENT_REPLY,
                    formParams = linkedMapOf(
                        "threadId" to threadId,
                        "commentId" to parentCommentId.toString(),
                        "content" to trimmed,
                        "resourceType" to "0"
                    )
                )
            } else {
                val base = ncmApi.sessionManager?.getApiBaseUrl().orEmpty()
                ncmApi.client.get("$base/comment") {
                    parameter("t", 2)
                    parameter("type", 0)
                    parameter("id", songId)
                    parameter("commentId", parentCommentId)
                    parameter("content", trimmed)
                    parameter("timestamp", System.currentTimeMillis())
                }.bodyAsText()
            }
            CommentParser.parseActionResponse(
                raw = body,
                currentUserId = currentUserId(ncmApi),
                defaultError = "回复评论失败"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "replyComment failed: ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun deleteComment(
        ncmApi: NcmApi,
        songId: Long,
        commentId: Long
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (ncmApi.sessionManager?.isLoggedIn() != true) {
            return@withContext Result.failure(IllegalStateException("请先登录网易云账号"))
        }
        try {
            val threadId = CommentHelpers.songThreadId(songId)
            val body = if (ncmApi.isDirectMode) {
                ncmApi.directClient.postXeapi(
                    client = ncmApi.client,
                    url = NeteaseEndpoints.URL_XEAPI_COMMENT_DELETE,
                    formParams = linkedMapOf(
                        "threadId" to threadId,
                        "commentId" to commentId.toString()
                    )
                )
            } else {
                val base = ncmApi.sessionManager?.getApiBaseUrl().orEmpty()
                ncmApi.client.get("$base/comment") {
                    parameter("t", 0)
                    parameter("type", 0)
                    parameter("id", songId)
                    parameter("commentId", commentId)
                    parameter("timestamp", System.currentTimeMillis())
                }.bodyAsText()
            }
            CommentParser.parseActionResponse(
                raw = body,
                currentUserId = currentUserId(ncmApi),
                defaultError = "删除评论失败"
            ).map { Unit }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "deleteComment failed: ${e.message}")
            Result.failure(e)
        }
    }
}
