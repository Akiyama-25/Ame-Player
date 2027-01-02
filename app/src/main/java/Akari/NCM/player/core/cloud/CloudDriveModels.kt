package Akari.NCM.player.core.cloud

import Akari.NCM.player.core.NcmArtistBrief
import Akari.NCM.player.core.PlayableMedia

enum class CloudSongFilter(val label: String) {
    ALL("全部"),
    MATCHED("已匹配"),
    UNMATCHED("未匹配")
}

data class CloudSong(
    val cloudFileId: Long,
    val playSongId: Long,
    val title: String,
    val artist: String,
    val album: String,
    val coverUrl: String? = null,
    val durationMs: Long = 0L,
    val bitrateKbps: Int = 0,
    val fileSizeBytes: Long = 0L,
    val fileName: String = "",
    val addTimeMs: Long = 0L,
    val isUnmatched: Boolean = false,
    val albumId: Long = 0L,
    val artistsList: List<NcmArtistBrief> = emptyList(),
    val mvId: Long = 0L
) {
    fun toPlayableMedia(): PlayableMedia.Online = PlayableMedia.Online(
        id = playSongId.toString(),
        title = title,
        artist = artist,
        album = album,
        coverUrl = coverUrl,
        durationMs = durationMs,
        albumId = albumId,
        artistsList = artistsList,
        mvId = mvId,
        isCloudDrive = true,
        isCloudUnmatched = isUnmatched,
        cloudFileId = cloudFileId
    )
}

data class CloudQuota(
    val usedBytes: Long = 0L,
    val maxBytes: Long = 0L,
    val songCount: Int = 0
) {
    val usageFraction: Float
        get() = if (maxBytes > 0L) (usedBytes.toDouble() / maxBytes.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
}

data class CloudListPage(
    val songs: List<CloudSong> = emptyList(),
    val quota: CloudQuota = CloudQuota(),
    val hasMore: Boolean = false
)

data class CloudOriginalFile(
    val url: String,
    val fileName: String = "",
    val fileSizeBytes: Long = 0L
) {
    val extension: String
        get() = fileName.substringAfterLast('.', "").lowercase().ifBlank { "mp3" }
}

data class CloudUploadCheckResult(
    val songId: String,
    val needUpload: Boolean
)

data class CloudNosTokenResult(
    val bucket: String,
    val token: String,
    val objectKey: String,
    val resourceId: Long,
    val docId: String = ""
)

enum class CloudUploadStatus(val label: String) {
    QUEUED("等待中"),
    DECRYPTING_NCM("流式解密 NCM"),
    CHECKING("校验查重"),
    ALLOCATING_TOKEN("申请凭证"),
    UPLOADING("上传中"),
    REGISTERING("登记信息"),
    PUBLISHING("发布到云盘"),
    SUCCESS("已上传"),
    FAILED("上传失败")
}

data class CloudUploadMetadata(
    val title: String,
    val artist: String,
    val album: String,
    val bitrateBps: Int = 999_000,
    val uploadFileName: String,
    val extension: String,
    val mimeType: String,
    val isNcmDecrypted: Boolean = false
)

data class CloudUploadTaskState(
    val id: String,
    val sourceKey: String,
    val displayName: String,
    val status: CloudUploadStatus = CloudUploadStatus.QUEUED,
    val progress: Float = 0f,
    val fileSizeBytes: Long = 0L,
    val md5: String? = null,
    val checkedSongId: String? = null,
    val needUpload: Boolean? = null,
    val instantUploaded: Boolean = false,
    val isNcmDecrypted: Boolean = false,
    val metadata: CloudUploadMetadata? = null,
    val errorMessage: String? = null
) {
    val isActive: Boolean
        get() = status != CloudUploadStatus.SUCCESS && status != CloudUploadStatus.FAILED
}

data class CloudUploadBatchResult(
    val succeeded: Int,
    val failed: Int
)

object CloudFormatters {
    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format("%.2f GB", bytes / gb)
            bytes >= mb -> String.format("%.1f MB", bytes / mb)
            bytes >= kb -> String.format("%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun sanitizeCloudUploadBaseName(fileName: String, ext: String): String {
        val withoutExt = if (ext.isNotBlank() && fileName.endsWith(".$ext", ignoreCase = true)) {
            fileName.dropLast(ext.length + 1)
        } else {
            fileName.substringBeforeLast('.', fileName)
        }
        return withoutExt
            .replace(Regex("\\s+"), "")
            .replace(".", "_")
            .ifBlank { "audio_${System.currentTimeMillis()}" }
    }
}
