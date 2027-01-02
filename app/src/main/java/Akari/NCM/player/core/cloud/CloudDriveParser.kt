package Akari.NCM.player.core.cloud

import Akari.NCM.player.core.NcmArtistBrief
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
 * Pure Kotlin parser for NetEase Cloud Drive endpoints (/weapi/v1/cloud/get, upload/check,
 * nos/token/alloc, upload/cloud/info/v2, cloud/pub/v2, /eapi/cloud/dowonload).
 */
internal object CloudDriveParser {
    private const val MATCH_TYPE_UNMATCHED = "unmatched"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val JsonElement?.objOrNull: JsonObject? get() = this as? JsonObject
    private val JsonElement?.arrOrNull: JsonArray? get() = this as? JsonArray
    private fun JsonObject.str(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    fun parseCloudListResponse(raw: String): CloudListPage {
        val root = json.parseToJsonElement(raw).objOrNull
            ?: throw IllegalStateException("云盘响应格式无效")
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 200) {
            throw IllegalStateException(extractError(root, code, "获取云盘列表失败"))
        }

        val count = root["count"]?.jsonPrimitive?.intOrNull ?: 0
        val usedBytes = root["size"]?.jsonPrimitive?.longOrNull
            ?: root["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            ?: 0L
        val maxBytes = root["maxSize"]?.jsonPrimitive?.longOrNull
            ?: root["maxSize"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            ?: 0L
        val hasMore = root["hasMore"]?.jsonPrimitive?.booleanOrNull ?: false

        val songs = root["data"].arrOrNull?.mapNotNull { el ->
            parseCloudSongItem(el.objOrNull)
        }.orEmpty()

        return CloudListPage(
            songs = songs,
            quota = CloudQuota(usedBytes = usedBytes, maxBytes = maxBytes, songCount = count),
            hasMore = hasMore
        )
    }

    internal fun parseCloudSongItem(obj: JsonObject?): CloudSong? {
        if (obj == null) return null
        val cloudFileId = obj["songId"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L } ?: return null
        val topName = obj.str("songName").orEmpty()
        val topArtist = obj.str("artist").orEmpty()
        val topAlbum = obj.str("album").orEmpty()
        val bitrate = obj["bitrate"]?.jsonPrimitive?.intOrNull ?: 0
        val fileSize = obj["fileSize"]?.jsonPrimitive?.longOrNull ?: 0L
        val fileName = obj.str("fileName").orEmpty()
        val addTime = obj["addTime"]?.jsonPrimitive?.longOrNull ?: 0L
        val matchType = obj.str("matchType").orEmpty()
        val isUnmatched = matchType.equals(MATCH_TYPE_UNMATCHED, ignoreCase = true)

        val simpleSong = obj["simpleSong"].objOrNull
        val simpleId = simpleSong?.get("id")?.jsonPrimitive?.longOrNull ?: 0L
        val simpleName = simpleSong?.str("name").orEmpty()
        val rawDurationMs = simpleSong?.get("dt")?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }
            ?: simpleSong?.get("duration")?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }
            ?: obj["duration"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }
            ?: 0L
        val mvId = simpleSong?.get("mv")?.jsonPrimitive?.longOrNull ?: 0L

        val arArray = simpleSong?.get("ar").arrOrNull ?: simpleSong?.get("artists").arrOrNull
        val simpleArtists = arArray?.mapNotNull { aEl ->
            val aObj = aEl.objOrNull ?: return@mapNotNull null
            val name = aObj.str("name") ?: return@mapNotNull null
            NcmArtistBrief(
                id = aObj["id"]?.jsonPrimitive?.longOrNull ?: 0L,
                name = name
            )
        }.orEmpty()

        val alObj = simpleSong?.get("al").objOrNull ?: simpleSong?.get("album").objOrNull
        val simpleAlbumId = alObj?.get("id")?.jsonPrimitive?.longOrNull ?: 0L
        val simpleAlbumName = alObj?.str("name").orEmpty()
        val simplePicUrl = alObj?.str("picUrl")?.replace("http://", "https://")

        // Important NetEase quirk:
        // - When matched, top-level artist/album remain the uploader's stale tags; simpleSong.ar/al hold real metadata.
        // - When unmatched, simpleSong.al.picUrl is a generic NetEase placeholder icon, not real cover art.
        val resolvedTitle = topName.ifBlank { simpleName }.ifBlank { fileName.substringBeforeLast('.', fileName) }
        val resolvedArtist = if (isUnmatched) {
            topArtist.ifBlank { "未知歌手" }
        } else {
            simpleArtists.joinToString("/") { it.name }.ifBlank { topArtist.ifBlank { "未知歌手" } }
        }
        val resolvedAlbum = if (isUnmatched) {
            topAlbum
        } else {
            simpleAlbumName.ifBlank { topAlbum }
        }
        val resolvedCover = if (isUnmatched) null else simplePicUrl
        val playSongId = if (!isUnmatched && simpleId > 0L) simpleId else cloudFileId
        val normalizedBitrateKbps = if (bitrate > 10_000) bitrate / 1000 else bitrate
        val resolvedDurationMs = rawDurationMs.takeIf { it > 0L }
            ?: if (fileSize > 0L && normalizedBitrateKbps > 0) {
                (fileSize * 8L) / normalizedBitrateKbps.toLong()
            } else {
                0L
            }

        return CloudSong(
            cloudFileId = cloudFileId,
            playSongId = playSongId,
            title = resolvedTitle,
            artist = resolvedArtist,
            album = resolvedAlbum,
            coverUrl = resolvedCover,
            durationMs = resolvedDurationMs,
            bitrateKbps = normalizedBitrateKbps,
            fileSizeBytes = fileSize,
            fileName = fileName,
            addTimeMs = addTime,
            isUnmatched = isUnmatched,
            albumId = if (isUnmatched) 0L else simpleAlbumId,
            artistsList = if (isUnmatched) emptyList() else simpleArtists,
            mvId = if (isUnmatched) 0L else mvId
        )
    }

    fun parseUploadCheckResponse(raw: String): CloudUploadCheckResult {
        val root = json.parseToJsonElement(raw).objOrNull
            ?: throw IllegalStateException("云盘查重响应无效")
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 200) {
            throw IllegalStateException(extractError(root, code, "云盘文件查重失败"))
        }
        // Unrecognized files return a long hex string as songId, NOT a numeric Long!
        val songId = root["songId"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (songId.isBlank()) {
            throw IllegalStateException("云盘查重缺少 songId")
        }
        val needUpload = root["needUpload"]?.jsonPrimitive?.booleanOrNull ?: true
        return CloudUploadCheckResult(songId = songId, needUpload = needUpload)
    }

    fun parseNosTokenResponse(raw: String): CloudNosTokenResult {
        val root = json.parseToJsonElement(raw).objOrNull
            ?: throw IllegalStateException("NOS 凭证响应无效")
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 200) {
            throw IllegalStateException(extractError(root, code, "申请上传凭证失败"))
        }
        val result = root["result"].objOrNull
            ?: throw IllegalStateException("NOS 凭证缺少 result 字段")
        val token = result.str("token") ?: throw IllegalStateException("NOS 凭证缺少 token")
        val objectKey = result.str("objectKey") ?: throw IllegalStateException("NOS 凭证缺少 objectKey")
        val resourceId = result["resourceId"]?.jsonPrimitive?.longOrNull
            ?: result["resourceId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            ?: throw IllegalStateException("NOS 凭证缺少 resourceId")
        val bucket = result.str("bucket").orEmpty()
        val docId = result["docId"]?.jsonPrimitive?.contentOrNull.orEmpty()
        return CloudNosTokenResult(
            bucket = bucket,
            token = token,
            objectKey = objectKey,
            resourceId = resourceId,
            docId = docId
        )
    }

    fun parseRegisterInfoResponse(raw: String): String {
        val root = json.parseToJsonElement(raw).objOrNull
            ?: throw IllegalStateException("登记云盘信息响应无效")
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 200) {
            throw IllegalStateException(extractError(root, code, "登记云盘曲目信息失败"))
        }
        val songId = root["songId"]?.jsonPrimitive?.contentOrNull?.trim()
            ?: root["privateCloud"].objOrNull?.get("songId")?.jsonPrimitive?.contentOrNull?.trim()
            ?: ""
        if (songId.isBlank()) {
            throw IllegalStateException("登记云盘信息后缺少 songId")
        }
        return songId
    }

    fun parseActionCode(raw: String, defaultError: String): Result<Unit> {
        return try {
            val root = json.parseToJsonElement(raw).objOrNull
                ?: return Result.failure(IllegalStateException("云盘响应格式无效"))
            val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
            if (code == 200) Result.success(Unit)
            else Result.failure(IllegalStateException(extractError(root, code, defaultError)))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun parseOriginalFileResponse(raw: String): Pair<Int, CloudOriginalFile?> {
        val root = runCatching { json.parseToJsonElement(raw).objOrNull }.getOrNull() ?: return -1 to null
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        val url = root.str("url")
        if (code == 200 && !url.isNullOrBlank()) {
            return code to CloudOriginalFile(
                url = url,
                fileName = root.str("name").orEmpty(),
                fileSizeBytes = root["size"]?.jsonPrimitive?.longOrNull ?: 0L
            )
        }
        return code to null
    }

    internal fun extractError(root: JsonObject, code: Int, fallback: String): String {
        val msg = root.str("message") ?: root.str("msg")
        if (!msg.isNullOrBlank()) return msg
        return when (code) {
            301 -> "请先登录网易云账号"
            405 -> "操作过于频繁，请稍后再试"
            509 -> "云盘空间不足或文件超出限制"
            else -> "$fallback (code=$code)"
        }
    }
}
