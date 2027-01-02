package Akari.NCM.player.api

import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.cloud.CloudDriveParser
import Akari.NCM.player.core.cloud.CloudListPage
import Akari.NCM.player.core.cloud.CloudNosTokenResult
import Akari.NCM.player.core.cloud.CloudOriginalFile
import Akari.NCM.player.core.cloud.CloudUploadCheckResult
import Akari.NCM.player.data.UserSessionManager
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal interface CloudUploadApiGateway {
    suspend fun checkUpload(md5: String, fileSize: Long, bitrateBps: Int): CloudUploadCheckResult
    suspend fun allocNosToken(ext: String, filename: String, md5: String): CloudNosTokenResult
    suspend fun registerCloudInfo(
        md5: String,
        checkedSongId: String,
        fileName: String,
        songTitle: String,
        artist: String,
        album: String,
        bitrateBps: Int,
        resourceId: Long
    ): String

    suspend fun publishCloudSong(registeredSongId: String)
}

/**
 * NetEase Cloud Music Private Cloud Drive API client (list, delete, match, original file URL, upload stages).
 */
object NcmCloudDriveApi {
    private const val TAG = "NcmCloudDriveApi"

    private fun extractCsrfToken(ncmApi: NcmApi): String {
        val raw = ncmApi.sessionManager?.getCookie().orEmpty()
        val cleaned = UserSessionManager.cleanCookieString(raw)
        return Regex("(?:^|;\\s*)__csrf=([^;]+)").find(cleaned)?.groupValues?.getOrNull(1).orEmpty()
    }

    private fun withCsrfQuery(url: String, csrf: String): String =
        if (csrf.isNotBlank()) "$url?csrf_token=$csrf" else url

    internal fun uploadGateway(ncmApi: NcmApi): CloudUploadApiGateway = object : CloudUploadApiGateway {
        override suspend fun checkUpload(md5: String, fileSize: Long, bitrateBps: Int): CloudUploadCheckResult =
            checkCloudUpload(ncmApi, md5 = md5, fileSize = fileSize, bitrateBps = bitrateBps)

        override suspend fun allocNosToken(ext: String, filename: String, md5: String): CloudNosTokenResult =
            allocCloudAudioNosToken(ncmApi, ext = ext, filename = filename, md5 = md5)

        override suspend fun registerCloudInfo(
            md5: String,
            checkedSongId: String,
            fileName: String,
            songTitle: String,
            artist: String,
            album: String,
            bitrateBps: Int,
            resourceId: Long
        ): String = registerCloudSongInfo(
            ncmApi = ncmApi,
            md5 = md5,
            checkedSongId = checkedSongId,
            fileName = fileName,
            songTitle = songTitle,
            artist = artist,
            album = album,
            bitrateBps = bitrateBps,
            resourceId = resourceId
        )

        override suspend fun publishCloudSong(registeredSongId: String) {
            publishCloudTrack(ncmApi, registeredSongId)
        }
    }

    suspend fun getCloudSongs(
        ncmApi: NcmApi,
        offset: Int = 0,
        limit: Int = 100
    ): Result<CloudListPage> = withContext(Dispatchers.IO) {
        if (ncmApi.sessionManager?.isLoggedIn() != true) {
            return@withContext Result.failure(IllegalStateException("请先登录网易云账号"))
        }
        try {
            val body = if (ncmApi.isDirectMode) {
                val payload = buildJsonObject {
                    put("limit", limit.coerceIn(1, 500))
                    put("offset", offset.coerceAtLeast(0))
                }.toString()
                val (respBody, _) = ncmApi.directClient.postWeapi(
                    ncmApi.client,
                    NeteaseEndpoints.URL_WEAPI_CLOUD_GET,
                    payload
                )
                respBody
            } else {
                val base = ncmApi.sessionManager?.getApiBaseUrl().orEmpty()
                ncmApi.client.get("$base/user/cloud") {
                    parameter("limit", limit)
                    parameter("offset", offset)
                    parameter("timestamp", System.currentTimeMillis())
                }.bodyAsText()
            }
            Result.success(CloudDriveParser.parseCloudListResponse(body))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "getCloudSongs failed: ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun deleteCloudSongs(
        ncmApi: NcmApi,
        songIds: List<Long>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (ncmApi.sessionManager?.isLoggedIn() != true) {
            return@withContext Result.failure(IllegalStateException("请先登录网易云账号"))
        }
        if (songIds.isEmpty()) return@withContext Result.success(Unit)
        try {
            val body = if (ncmApi.isDirectMode) {
                val csrf = extractCsrfToken(ncmApi)
                val payload = buildJsonObject {
                    put("songIds", JsonArray(songIds.map { JsonPrimitive(it) }))
                    if (csrf.isNotBlank()) put("csrf_token", csrf)
                }.toString()
                val (respBody, _) = ncmApi.directClient.postWeapi(
                    ncmApi.client,
                    withCsrfQuery(NeteaseEndpoints.URL_WEAPI_CLOUD_DEL, csrf),
                    payload
                )
                respBody
            } else {
                val base = ncmApi.sessionManager?.getApiBaseUrl().orEmpty()
                ncmApi.client.get("$base/user/cloud/del") {
                    parameter("id", songIds.joinToString(","))
                    parameter("timestamp", System.currentTimeMillis())
                }.bodyAsText()
            }
            CloudDriveParser.parseActionCode(body, "删除云盘歌曲失败")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "deleteCloudSongs failed: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Match a cloud song to an official NetEase song ID (`targetSongId > 0`) or unmatch (`targetSongId == 0L`).
     */
    suspend fun matchCloudSong(
        ncmApi: NcmApi,
        cloudSongId: Long,
        targetSongId: Long
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (ncmApi.sessionManager?.isLoggedIn() != true) {
            return@withContext Result.failure(IllegalStateException("请先登录网易云账号"))
        }
        val userId = ncmApi.sessionManager?.getUserProfile()?.userId
            ?: ncmApi.getUserProfile()?.userId
            ?: return@withContext Result.failure(IllegalStateException("未能获取当前用户 ID"))
        try {
            val body = if (ncmApi.isDirectMode) {
                val csrf = extractCsrfToken(ncmApi)
                val payload = buildJsonObject {
                    put("userId", userId)
                    put("songId", cloudSongId)
                    put("adjustSongId", targetSongId)
                    if (csrf.isNotBlank()) put("csrf_token", csrf)
                }.toString()
                val (respBody, _) = ncmApi.directClient.postWeapi(
                    ncmApi.client,
                    withCsrfQuery(NeteaseEndpoints.URL_WEAPI_CLOUD_MATCH, csrf),
                    payload
                )
                respBody
            } else {
                val base = ncmApi.sessionManager?.getApiBaseUrl().orEmpty()
                ncmApi.client.get("$base/cloud/match") {
                    parameter("uid", userId)
                    parameter("sid", cloudSongId)
                    parameter("asid", targetSongId)
                    parameter("timestamp", System.currentTimeMillis())
                }.bodyAsText()
            }
            CloudDriveParser.parseActionCode(
                body,
                if (targetSongId == 0L) "取消匹配失败" else "匹配云盘曲目失败"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "matchCloudSong failed: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Fetches the original uploaded cloud file direct download URL via `/eapi/cloud/dowonload`.
     * Performs dual-ID resolution: tries [playSongId] first (where matched tracks re-attach),
     * then falls back to [cloudFileId] if different and the first attempt did not succeed.
     */
    suspend fun getCloudOriginalFile(
        ncmApi: NcmApi,
        playSongId: Long,
        cloudFileId: Long
    ): Result<CloudOriginalFile> = withContext(Dispatchers.IO) {
        if (ncmApi.sessionManager?.isLoggedIn() != true) {
            return@withContext Result.failure(IllegalStateException("请先登录网易云账号"))
        }
        try {
            val primaryId = if (playSongId > 0L) playSongId else cloudFileId
            if (primaryId <= 0L) {
                return@withContext Result.failure(IllegalArgumentException("无效的云盘歌曲 ID"))
            }
            val (firstCode, firstFile) = fetchCloudOriginalSingle(ncmApi, primaryId)
            if (firstFile != null) return@withContext Result.success(firstFile)
            if (firstCode == 301) {
                return@withContext Result.failure(IllegalStateException("登录状态已失效，请重新登录"))
            }

            if (cloudFileId > 0L && cloudFileId != primaryId) {
                val (fallbackCode, fallbackFile) = fetchCloudOriginalSingle(ncmApi, cloudFileId)
                if (fallbackFile != null) return@withContext Result.success(fallbackFile)
                return@withContext Result.failure(
                    IllegalStateException("未能获取云盘原文件直链 (code=$fallbackCode)")
                )
            }
            Result.failure(IllegalStateException("未能获取云盘原文件直链 (code=$firstCode)"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "getCloudOriginalFile failed: ${e.message}")
            Result.failure(e)
        }
    }

    private suspend fun fetchCloudOriginalSingle(ncmApi: NcmApi, songId: Long): Pair<Int, CloudOriginalFile?> {
        val payload = buildJsonObject { put("songId", songId) }.toString()
        val body = ncmApi.directClient.postEapi(
            ncmApi.client,
            NeteaseEndpoints.URL_EAPI_CLOUD_DOWNLOAD,
            NeteaseEndpoints.PATH_EAPI_CLOUD_DOWNLOAD,
            payload
        )
        return CloudDriveParser.parseOriginalFileResponse(body)
    }

    // ── Upload WeAPI stages (used directly even in proxy mode for reliable streaming) ──

    suspend fun checkCloudUpload(
        ncmApi: NcmApi,
        md5: String,
        fileSize: Long,
        bitrateBps: Int = 999_000
    ): CloudUploadCheckResult = withContext(Dispatchers.IO) {
        val csrf = extractCsrfToken(ncmApi)
        val payload = buildJsonObject {
            put("bitrate", bitrateBps.coerceAtLeast(128_000).toString())
            put("ext", "")
            put("length", fileSize)
            put("md5", md5)
            put("songId", "0")
            put("version", 1)
            if (csrf.isNotBlank()) put("csrf_token", csrf)
        }.toString()
        val (body, _) = ncmApi.directClient.postWeapi(
            ncmApi.client,
            withCsrfQuery(NeteaseEndpoints.URL_WEAPI_CLOUD_UPLOAD_CHECK, csrf),
            payload
        )
        CloudDriveParser.parseUploadCheckResponse(body)
    }

    suspend fun allocCloudAudioNosToken(
        ncmApi: NcmApi,
        ext: String,
        filename: String,
        md5: String
    ): CloudNosTokenResult = withContext(Dispatchers.IO) {
        val csrf = extractCsrfToken(ncmApi)
        val payload = buildJsonObject {
            put("bucket", "")
            put("ext", ext.lowercase().ifBlank { "mp3" })
            put("filename", filename)
            put("local", false)
            put("nos_product", 3)
            put("type", "audio")
            put("md5", md5)
            if (csrf.isNotBlank()) put("csrf_token", csrf)
        }.toString()
        val (body, _) = ncmApi.directClient.postWeapi(
            ncmApi.client,
            withCsrfQuery(NeteaseEndpoints.URL_WEAPI_NOS_TOKEN_ALLOC, csrf),
            payload
        )
        CloudDriveParser.parseNosTokenResponse(body)
    }

    suspend fun registerCloudSongInfo(
        ncmApi: NcmApi,
        md5: String,
        checkedSongId: String,
        fileName: String,
        songTitle: String,
        artist: String,
        album: String,
        bitrateBps: Int,
        resourceId: Long
    ): String = withContext(Dispatchers.IO) {
        val csrf = extractCsrfToken(ncmApi)
        val payload = buildJsonObject {
            put("md5", md5)
            put("songid", checkedSongId)
            put("filename", fileName)
            put("song", songTitle.ifBlank { fileName.substringBeforeLast('.', fileName) })
            put("album", album.ifBlank { "未知专辑" })
            put("artist", artist.ifBlank { "未知艺术家" })
            put("bitrate", bitrateBps.coerceAtLeast(128_000).toString())
            put("resourceId", resourceId)
            if (csrf.isNotBlank()) put("csrf_token", csrf)
        }.toString()
        val (body, _) = ncmApi.directClient.postWeapi(
            ncmApi.client,
            withCsrfQuery(NeteaseEndpoints.URL_WEAPI_CLOUD_INFO_V2, csrf),
            payload
        )
        CloudDriveParser.parseRegisterInfoResponse(body)
    }

    suspend fun publishCloudTrack(
        ncmApi: NcmApi,
        registeredSongId: String
    ) = withContext(Dispatchers.IO) {
        val csrf = extractCsrfToken(ncmApi)
        val payload = buildJsonObject {
            put("songid", registeredSongId)
            if (csrf.isNotBlank()) put("csrf_token", csrf)
        }.toString()
        val (body, _) = ncmApi.directClient.postWeapi(
            ncmApi.client,
            withCsrfQuery(NeteaseEndpoints.URL_WEAPI_CLOUD_PUB_V2, csrf),
            payload
        )
        CloudDriveParser.parseActionCode(body, "发布云盘曲目失败").getOrThrow()
    }
}
