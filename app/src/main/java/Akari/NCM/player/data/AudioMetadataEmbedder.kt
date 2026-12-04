package Akari.NCM.player.data

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.NcmArtistBrief
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.extractArtistCandidates
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

@Serializable
data class EmbeddedNcmMetadata(
    val songId: Long,
    val title: String,
    val artists: List<NcmArtistBrief> = emptyList(),
    val album: String = "",
    val albumId: Long = 0L,
    val coverUrl: String? = null,
    val durationMs: Long = 0L,
    val lyrics: String? = null,
    val translatedLyrics: String? = null
) {
    val artistDisplay: String
        get() = artists.mapNotNull { it.name.takeIf { n -> n.isNotBlank() } }.joinToString("/")
}

/**
 * 纯 Kotlin 音频容器元数据嵌入与读取引擎（支持 FLAC / MP3 / M4A）：
 * - 写入标准标签（标题、艺术家、专辑、歌词、内嵌封面），兼容系统媒体库与第三方播放器；
 * - 写入网易云官方兼容的 `163 key(Don't modify):...` 加密标签，以及明文 `NCM_SONG_ID` /
 *   `NCM_ALBUM_ID` / `NCM_ARTIST_IDS` / `NCM_ARTISTS_JSON` / `NCM_COVER_URL` / `NCM_DURATION_MS` / `NCM_TLYRICS`，
 *   便于 Ame Player 在本地扫描与云端歌单匹配时精准识别歌曲、歌手与专辑 UID；
 * - 音频帧全程流式原样拷贝，零重编码、零音质损失，并保留原有 ReplayGain 等无关标签。
 */
object AudioMetadataEmbedder {
    private const val TAG = "AudioMetaEmbedder"
    private const val NCM_163_KEY_PREFIX = "163 key(Don't modify):"
    private const val MAX_FLAC_BLOCK_SIZE = 0xFFFFFF
    private const val MAX_COVER_BYTES = 12 * 1024 * 1024
    private const val MAX_TAG_READ_BYTES = 16 * 1024 * 1024
    private const val MP4_FREEFORM_MEAN = "Akari.NCM.player"

    const val TAG_NCM_SONG_ID = "NCM_SONG_ID"
    const val TAG_NCM_ALBUM_ID = "NCM_ALBUM_ID"
    const val TAG_NCM_ARTIST_IDS = "NCM_ARTIST_IDS"
    const val TAG_NCM_ARTISTS_JSON = "NCM_ARTISTS_JSON"
    const val TAG_NCM_COVER_URL = "NCM_COVER_URL"
    const val TAG_NCM_DURATION_MS = "NCM_DURATION_MS"
    const val TAG_NCM_TLYRICS = "NCM_TLYRICS"

    private val META_KEY = byteArrayOf(
        0x23, 0x31, 0x34, 0x6C, 0x6A, 0x6B, 0x5F, 0x21,
        0x5C, 0x5D, 0x26, 0x30, 0x55, 0x3C, 0x27, 0x28
    )

    private val MANAGED_VORBIS_KEYS = setOf(
        "TITLE", "ARTIST", "ALBUM", "LYRICS", "UNSYNCEDLYRICS", "DESCRIPTION",
        TAG_NCM_SONG_ID, TAG_NCM_ALBUM_ID, TAG_NCM_ARTIST_IDS,
        TAG_NCM_ARTISTS_JSON, TAG_NCM_COVER_URL, TAG_NCM_DURATION_MS, TAG_NCM_TLYRICS
    )

    private val MANAGED_TXXX_KEYS = setOf(
        TAG_NCM_SONG_ID, TAG_NCM_ALBUM_ID, TAG_NCM_ARTIST_IDS,
        TAG_NCM_ARTISTS_JSON, TAG_NCM_COVER_URL, TAG_NCM_DURATION_MS, TAG_NCM_TLYRICS,
        "LYRICS", "UNSYNCEDLYRICS"
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val defaultHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    // =========================================================================
    // 1. 高层编排：补全网易云歌曲详情、歌词与封面并嵌入文件
    // =========================================================================

    suspend fun fetchCompleteMetadataForSong(
        song: PlayableMedia.Online,
        ncmApi: NcmApi?,
        httpClient: OkHttpClient = defaultHttpClient,
        allowNetworkFetch: Boolean = true
    ): Pair<EmbeddedNcmMetadata, ByteArray?> = withContext(Dispatchers.IO) {
        var resolvedSong = song
        var lyricsText: String? = null
        var translatedLyricsText: String? = null
        var coverBytes: ByteArray? = null

        if (allowNetworkFetch && ncmApi != null) {
            coroutineScope {
                val needsDetails = song.albumId <= 0L ||
                    song.artistsList.isEmpty() ||
                    song.artistsList.all { it.id <= 0L } ||
                    song.coverUrl.isNullOrBlank() ||
                    song.durationMs <= 0L

                val detailsDeferred = if (needsDetails) {
                    async {
                        withTimeoutOrNull(4_500L) {
                            runCatching { ncmApi.getSongDetails(listOf(song.id)).firstOrNull() }.getOrNull()
                        }
                    }
                } else null

                val lyricDeferred = async {
                    withTimeoutOrNull(4_500L) {
                        runCatching { ncmApi.getLyric(song.id) }.getOrNull()
                    }
                }

                val detailed = detailsDeferred?.await()
                if (detailed != null) {
                    resolvedSong = song.copy(
                        title = detailed.title.ifBlank { song.title },
                        artist = detailed.artist.ifBlank { song.artist },
                        album = detailed.album.ifBlank { song.album },
                        coverUrl = detailed.coverUrl?.takeIf { it.isNotBlank() } ?: song.coverUrl,
                        durationMs = detailed.durationMs.takeIf { it > 0L } ?: song.durationMs,
                        albumId = detailed.albumId.takeIf { it > 0L } ?: song.albumId,
                        artistsList = detailed.artistsList.ifEmpty { song.artistsList }
                    )
                }

                val coverUrlToFetch = resolvedSong.coverUrl?.takeIf {
                    it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
                }
                val coverDeferred = if (coverUrlToFetch != null) {
                    async {
                        withTimeoutOrNull(6_000L) {
                            fetchCoverImageBytes(coverUrlToFetch, httpClient)
                        }
                    }
                } else null

                val lyricData = lyricDeferred.await()
                lyricsText = lyricData?.lrc?.takeIf { it.isNotBlank() }
                translatedLyricsText = lyricData?.tlyric?.takeIf { it.isNotBlank() }
                coverBytes = coverDeferred?.await()
            }
        }

        val songIdLong = resolvedSong.id.toLongOrNull() ?: 0L
        val artists = resolvedSong.extractArtistCandidates()
        val metadata = EmbeddedNcmMetadata(
            songId = songIdLong,
            title = resolvedSong.title,
            artists = artists,
            album = resolvedSong.album,
            albumId = resolvedSong.albumId,
            coverUrl = resolvedSong.coverUrl,
            durationMs = resolvedSong.durationMs,
            lyrics = lyricsText,
            translatedLyrics = translatedLyricsText
        )
        metadata to coverBytes
    }

    /**
     * 为本地音频 URI（支持 `file://` 与 SAF `content://`）嵌入网易云元数据并安全写回原文件。
     */
    suspend fun embedMetadataIntoUri(
        context: Context,
        uri: Uri,
        metadata: EmbeddedNcmMetadata,
        coverBytes: ByteArray? = null,
        extensionHint: String = ""
    ): Result<EmbeddedNcmMetadata> = withContext(Dispatchers.IO) {
        val workDir = File(context.cacheDir, "embed_meta_tmp").apply { if (!exists()) mkdirs() }
        val tempFile = File(workDir, "work_${System.nanoTime()}.${extensionHint.ifBlank { "bin" }}")
        try {
            // 1. 先拷贝源文件到应用私有缓存目录，防止写坏原始音频
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                val src = File(uri.path!!)
                if (!src.exists() || !src.isFile) {
                    return@withContext Result.failure(IOException("本地音频文件不存在"))
                }
                src.inputStream().use { input ->
                    FileOutputStream(tempFile).use { output -> input.copyTo(output) }
                }
            } else {
                val input = context.contentResolver.openInputStream(uri)
                    ?: return@withContext Result.failure(IOException("无法读取该音频文件，请检查目录访问权限"))
                input.use { src ->
                    FileOutputStream(tempFile).use { output -> src.copyTo(output) }
                }
            }

            // 2. 在缓存文件上执行无损标签写入
            val embeddedOk = embedMetadataIntoFile(
                file = tempFile,
                extension = extensionHint,
                metadata = metadata,
                coverBytes = coverBytes
            )
            if (!embeddedOk) {
                return@withContext Result.failure(UnsupportedOperationException("当前音频容器暂不支持内嵌元数据（仅支持 FLAC / MP3 / M4A）"))
            }

            // 3. 安全写回原始文件
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                val dst = File(uri.path!!)
                val parent = dst.parentFile
                val atomicTmp = if (parent != null && parent.canWrite()) {
                    File(parent, ".${dst.name}.ame_tmp_${System.nanoTime()}")
                } else null
                if (atomicTmp != null) {
                    try {
                        tempFile.inputStream().use { input ->
                            FileOutputStream(atomicTmp).use { output -> input.copyTo(output) }
                        }
                        if (!atomicTmp.renameTo(dst)) {
                            atomicTmp.inputStream().use { input ->
                                FileOutputStream(dst, false).use { output -> input.copyTo(output) }
                            }
                            atomicTmp.delete()
                        }
                    } catch (e: Exception) {
                        runCatching { atomicTmp.delete() }
                        throw e
                    }
                } else {
                    tempFile.inputStream().use { input ->
                        FileOutputStream(dst, false).use { output -> input.copyTo(output) }
                    }
                }
            } else {
                val outStream = try {
                    context.contentResolver.openOutputStream(uri, "wt")
                        ?: context.contentResolver.openOutputStream(uri, "w")
                } catch (se: SecurityException) {
                    return@withContext Result.failure(
                        SecurityException("当前本地文件夹仅有只读权限，请在「设置 → 本地文件夹」重新授权该文件夹写入权限后重试", se)
                    )
                }
                    ?: return@withContext Result.failure(IOException("无法打开目标音频文件进行写入，请重新授权文件夹写入权限"))

                outStream.use { output ->
                    tempFile.inputStream().use { input ->
                        input.copyTo(output)
                    }
                    output.flush()
                }
            }

            AppLogger.i(TAG, "Successfully embedded NCM metadata (uid=${metadata.songId}) into $uri")
            Result.success(metadata)
        } catch (e: Exception) {
            AppLogger.e(TAG, "Failed to embed NCM metadata into $uri: ${e.message}", e)
            Result.failure(e)
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    /**
     * 直接对本地文件系统 [file] 进行无损标签嵌入（原地安全替换）。
     * @return true 表示成功写入标签，false 表示容器格式不支持写入（原文件保持不变）。
     */
    fun embedMetadataIntoFile(
        file: File,
        extension: String = "",
        metadata: EmbeddedNcmMetadata,
        coverBytes: ByteArray? = null
    ): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 4L) return false
        val validCover = coverBytes?.takeIf {
            it.size in 8..MAX_COVER_BYTES && LocalMediaMetadataHelper.isValidImageHeader(it)
        }
        val header = ByteArray(12)
        val headerRead = FileInputStream(file).use { readFullyUpTo(it, header, header.size) }
        val detectedKind = detectContainerKind(header, headerRead, extension.ifBlank { file.extension })
        val outTmp = File(file.parentFile ?: file.absoluteFile.parentFile, ".${file.name}.tagtmp_${System.nanoTime()}")
        return try {
            val wrote = when (detectedKind) {
                ContainerKind.FLAC -> rewriteFlacFile(file, outTmp, metadata, validCover)
                ContainerKind.MP3 -> rewriteMp3File(file, outTmp, metadata, validCover)
                ContainerKind.MP4 -> rewriteMp4File(file, outTmp, metadata, validCover)
                ContainerKind.UNSUPPORTED -> false
            }
            if (wrote && outTmp.exists() && outTmp.length() > 0L) {
                if (!outTmp.renameTo(file)) {
                    outTmp.inputStream().use { input ->
                        FileOutputStream(file, false).use { output -> input.copyTo(output) }
                    }
                    outTmp.delete()
                }
                true
            } else {
                outTmp.delete()
                false
            }
        } catch (e: Exception) {
            runCatching { outTmp.delete() }
            AppLogger.w(TAG, "embedMetadataIntoFile failed for ${file.name}: ${e.message}")
            false
        }
    }

    // =========================================================================
    // 2. 读取本地音频中内嵌的网易云 UID 与元数据
    // =========================================================================

    fun readEmbeddedNcmMetadata(contentResolver: ContentResolver?, uri: Uri): EmbeddedNcmMetadata? {
        return runCatching {
            val stream = if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                val f = File(uri.path!!)
                if (f.exists() && f.isFile) f.inputStream() else null
            } else {
                contentResolver?.openInputStream(uri)
            }
            stream?.use { readEmbeddedNcmMetadataFromStream(it) }
        }.getOrNull()
    }

    fun readEmbeddedNcmMetadata(file: File): EmbeddedNcmMetadata? {
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            file.inputStream().use { readEmbeddedNcmMetadataFromStream(it) }
        }.getOrNull()
    }

    fun readEmbeddedNcmMetadataFromStream(stream: InputStream): EmbeddedNcmMetadata? {
        val header = ByteArray(12)
        val read = readFullyUpTo(stream, header, header.size)
        if (read < 4) return null
        val kind = detectContainerKind(header, read, "")
        val fullStream = java.io.SequenceInputStream(ByteArrayInputStream(header, 0, read), stream)
        return when (kind) {
            ContainerKind.FLAC -> parseFlacNcmMetadata(fullStream)
            ContainerKind.MP3 -> parseId3NcmMetadata(fullStream)
            ContainerKind.MP4 -> parseMp4NcmMetadata(fullStream)
            ContainerKind.UNSUPPORTED -> null
        }
    }

    fun extractEmbeddedTranslatedLyrics(context: Context, uri: Uri, isNcm: Boolean): String? {
        if (isNcm) return null
        return readEmbeddedNcmMetadata(context.contentResolver, uri)?.translatedLyrics?.takeIf { it.isNotBlank() }
    }

    fun extractEmbeddedMp4CoverBytes(contentResolver: ContentResolver?, uri: Uri): ByteArray? {
        return runCatching {
            val stream = if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                val f = File(uri.path!!)
                if (f.exists() && f.isFile) f.inputStream() else null
            } else {
                contentResolver?.openInputStream(uri)
            }
            stream?.use { parseMp4CoverBytes(it) }
        }.getOrNull()
    }

    // =========================================================================
    // 3. 网易云 163 key(Don't modify) 编解码
    // =========================================================================

    internal fun encode163Key(metadata: EmbeddedNcmMetadata, format: String): String {
        val obj = JSONObject().apply {
            put("musicId", metadata.songId)
            put("musicName", metadata.title)
            val artistArr = JSONArray()
            metadata.artists.forEach { artist ->
                artistArr.put(JSONArray().apply {
                    put(artist.name)
                    put(artist.id)
                })
            }
            put("artist", artistArr)
            put("albumId", metadata.albumId)
            put("album", metadata.album)
            if (!metadata.coverUrl.isNullOrBlank()) {
                put("albumPic", metadata.coverUrl)
            }
            if (metadata.durationMs > 0L) {
                put("duration", metadata.durationMs)
            }
            if (format.isNotBlank()) {
                put("format", format.lowercase())
            }
        }
        val plain = ("music:" + obj.toString()).toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(META_KEY, "AES"))
        val encrypted = cipher.doFinal(plain)
        val b64 = Base64.getEncoder().encodeToString(encrypted)
        return "$NCM_163_KEY_PREFIX$b64"
    }

    internal fun decode163Key(rawComment: String): EmbeddedNcmMetadata? {
        val trimmed = rawComment.trim()
        val idx = trimmed.indexOf(NCM_163_KEY_PREFIX)
        if (idx < 0) return null
        val payload = trimmed.substring(idx + NCM_163_KEY_PREFIX.length).trim()
        if (payload.isEmpty()) return null
        return runCatching {
            val decoded = Base64.getMimeDecoder().decode(payload)
            val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(META_KEY, "AES"))
            val plain = String(cipher.doFinal(decoded), Charsets.UTF_8)
            val clean = plain.substringAfter(":").trim()
            val root = JSONObject(clean)
            val metaObj = if (plain.startsWith("dj:")) {
                root.optJSONObject("mainMusic") ?: root
            } else {
                root
            }
            val songId = metaObj.optLong("musicId", 0L)
            if (songId <= 0L) return@runCatching null
            val artists = mutableListOf<NcmArtistBrief>()
            metaObj.optJSONArray("artist")?.let { arr ->
                for (i in 0 until arr.length()) {
                    when (val item = arr.opt(i)) {
                        is JSONArray -> {
                            val name = item.optString(0, "").trim()
                            val id = item.optLong(1, 0L)
                            if (name.isNotBlank()) artists.add(NcmArtistBrief(id = id, name = name))
                        }
                        is String -> {
                            val name = item.trim()
                            if (name.isNotBlank()) artists.add(NcmArtistBrief(id = 0L, name = name))
                        }
                    }
                }
            }
            val rawPic = metaObj.optString("albumPic", "").trim()
            val coverUrl = if (rawPic.isNotBlank()) {
                rawPic.replace("http://", "https://")
            } else null

            EmbeddedNcmMetadata(
                songId = songId,
                title = metaObj.optString("musicName", "").trim(),
                artists = artists,
                album = metaObj.optString("album", "").trim(),
                albumId = metaObj.optLong("albumId", 0L),
                coverUrl = coverUrl,
                durationMs = metaObj.optLong("duration", 0L)
            )
        }.getOrNull()
    }

    // =========================================================================
    // 4. FLAC 容器读写（保留全部音频帧与非托管 Vorbis Comment）
    // =========================================================================

    private fun rewriteFlacFile(
        srcFile: File,
        dstFile: File,
        metadata: EmbeddedNcmMetadata,
        coverBytes: ByteArray?
    ): Boolean {
        RandomAccessFile(srcFile, "r").use { raf ->
            val magic = ByteArray(4)
            if (raf.read(magic) < 4 || String(magic, Charsets.US_ASCII) != "fLaC") {
                return false
            }

            val preservedBlocks = mutableListOf<Pair<Int, ByteArray>>()
            val existingComments = mutableListOf<Pair<String, String>>()
            var existingVendor = "AmePlayer"
            val existingPictures = mutableListOf<Pair<Int, ByteArray>>()

            var isLast = false
            var guard = 0
            while (!isLast && guard++ < 256) {
                val hdr = ByteArray(4)
                if (raf.read(hdr) < 4) return false
                val b0 = hdr[0].toInt() and 0xFF
                isLast = (b0 and 0x80) != 0
                val blockType = b0 and 0x7F
                val len = ((hdr[1].toInt() and 0xFF) shl 16) or
                    ((hdr[2].toInt() and 0xFF) shl 8) or
                    (hdr[3].toInt() and 0xFF)
                val data = ByteArray(len)
                raf.readFully(data)

                when (blockType) {
                    1 -> { /* 跳过旧 PADDING，按需重建 */ }
                    4 -> {
                        val (vendor, parsed) = parseVorbisCommentBlock(data)
                        if (vendor.isNotBlank()) existingVendor = vendor
                        existingComments.addAll(parsed)
                    }
                    6 -> {
                        val picType = if (data.size >= 4) {
                            ByteBuffer.wrap(data, 0, 4).order(ByteOrder.BIG_ENDIAN).int
                        } else 0
                        existingPictures.add(picType to data)
                    }
                    else -> preservedBlocks.add(blockType to data)
                }
            }
            val audioStartOffset = raf.filePointer

            // 合并 Vorbis Comment：保留非托管标签（如 ReplayGain），覆盖网易云与标准标签
            val mergedComments = mutableListOf<Pair<String, String>>()
            for ((k, v) in existingComments) {
                if (k.uppercase() !in MANAGED_VORBIS_KEYS) {
                    mergedComments.add(k to v)
                }
            }
            appendManagedComments(mergedComments, metadata, format = "flac")

            val outputBlocks = mutableListOf<Pair<Int, ByteArray>>()
            // STREAMINFO 必须位于首位
            val streamInfo = preservedBlocks.firstOrNull { it.first == 0 } ?: return false
            outputBlocks.add(streamInfo)
            preservedBlocks.filter { it.first != 0 }.forEach { outputBlocks.add(it) }

            val vcBytes = buildVorbisCommentBlock(existingVendor, mergedComments)
            if (vcBytes.size <= MAX_FLAC_BLOCK_SIZE) {
                outputBlocks.add(4 to vcBytes)
            }

            if (coverBytes != null) {
                val picBlock = buildFlacPictureBlock(coverBytes)
                if (picBlock.size <= MAX_FLAC_BLOCK_SIZE) {
                    outputBlocks.add(6 to picBlock)
                }
                // 保留非封面（picType != 3）的其他图片块
                existingPictures.filter { it.first != 3 }.forEach { outputBlocks.add(6 to it.second) }
            } else {
                existingPictures.forEach { outputBlocks.add(6 to it.second) }
            }

            FileOutputStream(dstFile).use { out ->
                out.write("fLaC".toByteArray(Charsets.US_ASCII))
                for ((idx, block) in outputBlocks.withIndex()) {
                    val (type, data) = block
                    val lastFlag = if (idx == outputBlocks.lastIndex) 0x80 else 0x00
                    out.write(lastFlag or (type and 0x7F))
                    out.write((data.size ushr 16) and 0xFF)
                    out.write((data.size ushr 8) and 0xFF)
                    out.write(data.size and 0xFF)
                    out.write(data)
                }
                // 流式拷贝原始音频帧
                raf.seek(audioStartOffset)
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = raf.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
                out.flush()
            }
            return true
        }
    }

    private fun parseFlacNcmMetadata(stream: InputStream): EmbeddedNcmMetadata? {
        val magic = ByteArray(4)
        if (readFullyUpTo(stream, magic, 4) < 4 || String(magic, Charsets.US_ASCII) != "fLaC") {
            return null
        }
        val tagMap = mutableMapOf<String, String>()
        val artistEntries = mutableListOf<String>()
        var isLast = false
        var guard = 0
        while (!isLast && guard++ < 256) {
            val hdr = ByteArray(4)
            if (readFullyUpTo(stream, hdr, 4) < 4) break
            val b0 = hdr[0].toInt() and 0xFF
            isLast = (b0 and 0x80) != 0
            val blockType = b0 and 0x7F
            val len = ((hdr[1].toInt() and 0xFF) shl 16) or
                ((hdr[2].toInt() and 0xFF) shl 8) or
                (hdr[3].toInt() and 0xFF)
            if (blockType == 4 && len in 8..MAX_TAG_READ_BYTES) {
                val data = ByteArray(len)
                if (readFullyUpTo(stream, data, len) < len) break
                val (_, comments) = parseVorbisCommentBlock(data)
                for ((rawKey, value) in comments) {
                    val key = rawKey.uppercase()
                    if (key == "ARTIST" && value.isNotBlank()) {
                        artistEntries.add(value)
                    }
                    if (!tagMap.containsKey(key) || value.isNotBlank()) {
                        tagMap[key] = value
                    }
                }
                break
            } else {
                skipFully(stream, len.toLong())
            }
        }
        return assembleMetadataFromTagMap(tagMap, artistEntries)
    }

    private fun parseVorbisCommentBlock(data: ByteArray): Pair<String, List<Pair<String, String>>> {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.remaining() < 4) return "" to emptyList()
        val vendorLen = buf.int
        if (vendorLen < 0 || vendorLen > buf.remaining()) return "" to emptyList()
        val vendorBytes = ByteArray(vendorLen)
        buf.get(vendorBytes)
        val vendor = String(vendorBytes, Charsets.UTF_8)
        if (buf.remaining() < 4) return vendor to emptyList()
        val count = buf.int
        val result = ArrayList<Pair<String, String>>(count.coerceIn(0, 128))
        for (i in 0 until count) {
            if (buf.remaining() < 4) break
            val entryLen = buf.int
            if (entryLen <= 0 || entryLen > buf.remaining()) break
            val entryBytes = ByteArray(entryLen)
            buf.get(entryBytes)
            val s = String(entryBytes, Charsets.UTF_8)
            val eq = s.indexOf('=')
            if (eq > 0) {
                result.add(s.substring(0, eq).trim() to s.substring(eq + 1))
            }
        }
        return vendor to result
    }

    private fun buildVorbisCommentBlock(
        vendor: String,
        comments: List<Pair<String, String>>
    ): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeIntLE(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }
        val vendorBytes = vendor.toByteArray(Charsets.UTF_8)
        writeIntLE(vendorBytes.size)
        out.write(vendorBytes)
        writeIntLE(comments.size)
        for ((k, v) in comments) {
            val entry = "$k=$v".toByteArray(Charsets.UTF_8)
            writeIntLE(entry.size)
            out.write(entry)
        }
        return out.toByteArray()
    }

    private fun buildFlacPictureBlock(coverBytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeIntBE(v: Int) {
            out.write((v ushr 24) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write(v and 0xFF)
        }
        val mimeBytes = detectImageMimeType(coverBytes).toByteArray(Charsets.US_ASCII)
        writeIntBE(3) // Cover (front)
        writeIntBE(mimeBytes.size)
        out.write(mimeBytes)
        writeIntBE(0) // description length
        writeIntBE(0); writeIntBE(0); writeIntBE(0); writeIntBE(0) // width, height, depth, colors
        writeIntBE(coverBytes.size)
        out.write(coverBytes)
        return out.toByteArray()
    }

    // =========================================================================
    // 5. MP3 ID3v2.3 容器读写（保留原始 MPEG 帧与无关帧）
    // =========================================================================

    private fun rewriteMp3File(
        srcFile: File,
        dstFile: File,
        metadata: EmbeddedNcmMetadata,
        coverBytes: ByteArray?
    ): Boolean {
        RandomAccessFile(srcFile, "r").use { raf ->
            var audioStartOffset = 0L
            val preservedFrames = mutableListOf<Pair<String, ByteArray>>()
            var existingApicFrame: ByteArray? = null

            if (raf.length() >= 10L) {
                val hdr = ByteArray(10)
                raf.readFully(hdr)
                if (hdr[0] == 'I'.code.toByte() && hdr[1] == 'D'.code.toByte() && hdr[2] == '3'.code.toByte()) {
                    val versionMajor = hdr[3].toInt() and 0xFF
                    val flags = hdr[5].toInt() and 0xFF
                    val tagSize = syncSafeInt(hdr, 6)
                    val footerSize = if ((flags and 0x10) != 0) 10 else 0
                    if (tagSize in 0..MAX_TAG_READ_BYTES && 10L + tagSize + footerSize <= raf.length()) {
                        audioStartOffset = 10L + tagSize + footerSize
                        if (versionMajor == 3 || versionMajor == 4) {
                            val tagBody = ByteArray(tagSize)
                            raf.readFully(tagBody)
                            val parsedFrames = parseId3Frames(tagBody, versionMajor)
                            for ((frameId, frameData) in parsedFrames) {
                                when (frameId) {
                                    "TIT2", "TPE1", "TALB", "USLT", "COMM" -> { /* 替换为最新网易云元数据 */ }
                                    "APIC" -> {
                                        if (existingApicFrame == null) existingApicFrame = frameData
                                    }
                                    "TXXX" -> {
                                        val desc = extractTxxxKey(frameData)?.uppercase()
                                        if (desc == null || desc !in MANAGED_TXXX_KEYS) {
                                            preservedFrames.add(frameId to frameData)
                                        }
                                    }
                                    else -> preservedFrames.add(frameId to frameData)
                                }
                            }
                        }
                    }
                }
            }

            val frames = mutableListOf<Pair<String, ByteArray>>()
            frames.addAll(preservedFrames)

            if (metadata.title.isNotBlank()) {
                frames.add("TIT2" to buildId3TextFrameData(metadata.title))
            }
            if (metadata.artistDisplay.isNotBlank()) {
                frames.add("TPE1" to buildId3TextFrameData(metadata.artistDisplay))
            }
            if (metadata.album.isNotBlank()) {
                frames.add("TALB" to buildId3TextFrameData(metadata.album))
            }
            if (!metadata.lyrics.isNullOrBlank()) {
                frames.add("USLT" to buildId3UsltOrCommFrameData(metadata.lyrics))
            }
            if (metadata.songId > 0L) {
                frames.add("COMM" to buildId3UsltOrCommFrameData(encode163Key(metadata, format = "mp3")))
                frames.add("TXXX" to buildId3TxxxFrameData(TAG_NCM_SONG_ID, metadata.songId.toString()))
            }
            if (metadata.albumId > 0L) {
                frames.add("TXXX" to buildId3TxxxFrameData(TAG_NCM_ALBUM_ID, metadata.albumId.toString()))
            }
            val artistIdsCsv = metadata.artists.mapNotNull { it.id.takeIf { id -> id > 0L } }.joinToString(",")
            if (artistIdsCsv.isNotBlank()) {
                frames.add("TXXX" to buildId3TxxxFrameData(TAG_NCM_ARTIST_IDS, artistIdsCsv))
            }
            if (metadata.artists.isNotEmpty()) {
                frames.add("TXXX" to buildId3TxxxFrameData(TAG_NCM_ARTISTS_JSON, json.encodeToString(metadata.artists)))
            }
            if (!metadata.coverUrl.isNullOrBlank()) {
                frames.add("TXXX" to buildId3TxxxFrameData(TAG_NCM_COVER_URL, metadata.coverUrl))
            }
            if (metadata.durationMs > 0L) {
                frames.add("TXXX" to buildId3TxxxFrameData(TAG_NCM_DURATION_MS, metadata.durationMs.toString()))
            }
            if (!metadata.translatedLyrics.isNullOrBlank()) {
                frames.add("TXXX" to buildId3TxxxFrameData(TAG_NCM_TLYRICS, metadata.translatedLyrics))
            }

            if (coverBytes != null) {
                frames.add("APIC" to buildId3ApicFrameData(coverBytes))
            } else if (existingApicFrame != null) {
                frames.add("APIC" to existingApicFrame!!)
            }

            val bodyOut = ByteArrayOutputStream()
            for ((id, payload) in frames) {
                if (id.length != 4) continue
                bodyOut.write(id.toByteArray(Charsets.US_ASCII))
                bodyOut.write((payload.size ushr 24) and 0xFF)
                bodyOut.write((payload.size ushr 16) and 0xFF)
                bodyOut.write((payload.size ushr 8) and 0xFF)
                bodyOut.write(payload.size and 0xFF)
                bodyOut.write(0)
                bodyOut.write(0)
                bodyOut.write(payload)
            }
            val bodyBytes = bodyOut.toByteArray()

            FileOutputStream(dstFile).use { out ->
                out.write("ID3".toByteArray(Charsets.US_ASCII))
                out.write(3) // ID3v2.3
                out.write(0)
                out.write(0) // flags
                out.write(encodeSyncSafeInt(bodyBytes.size))
                out.write(bodyBytes)

                raf.seek(audioStartOffset)
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = raf.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
                out.flush()
            }
            return true
        }
    }

    private fun parseId3NcmMetadata(stream: InputStream): EmbeddedNcmMetadata? {
        val hdr = ByteArray(10)
        if (readFullyUpTo(stream, hdr, 10) < 10) return null
        if (hdr[0] != 'I'.code.toByte() || hdr[1] != 'D'.code.toByte() || hdr[2] != '3'.code.toByte()) {
            return null
        }
        val versionMajor = hdr[3].toInt() and 0xFF
        val tagSize = syncSafeInt(hdr, 6)
        if (tagSize <= 0 || tagSize > MAX_TAG_READ_BYTES) return null
        val body = ByteArray(tagSize)
        val total = readFullyUpTo(stream, body, tagSize)
        if (total < 10) return null

        val frames = parseId3Frames(body.copyOf(total), versionMajor)
        val tagMap = mutableMapOf<String, String>()
        val artistEntries = mutableListOf<String>()

        for ((frameId, frameData) in frames) {
            if (frameData.isEmpty()) continue
            val enc = frameData[0].toInt() and 0xFF
            when (frameId) {
                "TIT2" -> {
                    val v = decodeId3Text(frameData, 1, frameData.size - 1, enc).trim('\u0000', ' ')
                    if (v.isNotBlank()) tagMap["TITLE"] = v
                }
                "TPE1" -> {
                    val v = decodeId3Text(frameData, 1, frameData.size - 1, enc).trim('\u0000', ' ')
                    if (v.isNotBlank()) {
                        tagMap["ARTIST"] = v
                        artistEntries.add(v)
                    }
                }
                "TALB" -> {
                    val v = decodeId3Text(frameData, 1, frameData.size - 1, enc).trim('\u0000', ' ')
                    if (v.isNotBlank()) tagMap["ALBUM"] = v
                }
                "USLT" -> {
                    if (frameData.size > 4) {
                        val v = decodeId3StringAfterDescriptor(frameData, 4, enc)
                        if (!v.isNullOrBlank()) tagMap["LYRICS"] = v
                    }
                }
                "COMM" -> {
                    if (frameData.size > 4) {
                        val v = decodeId3StringAfterDescriptor(frameData, 4, enc)
                        if (!v.isNullOrBlank()) {
                            if (v.contains(NCM_163_KEY_PREFIX) || !tagMap.containsKey("DESCRIPTION")) {
                                tagMap["DESCRIPTION"] = v
                            }
                        }
                    }
                }
                "TXXX" -> {
                    val pair = extractTxxxKeyValue(frameData)
                    if (pair != null) {
                        tagMap[pair.first.uppercase()] = pair.second
                    }
                }
            }
        }
        return assembleMetadataFromTagMap(tagMap, artistEntries)
    }

    private fun parseId3Frames(tagBody: ByteArray, versionMajor: Int): List<Pair<String, ByteArray>> {
        val result = mutableListOf<Pair<String, ByteArray>>()
        val buf = ByteBuffer.wrap(tagBody)
        while (buf.remaining() >= 10) {
            val idBytes = ByteArray(4)
            buf.get(idBytes)
            if (idBytes[0].toInt() == 0) break
            val frameId = String(idBytes, Charsets.US_ASCII)
            val frameSize = if (versionMajor >= 4) {
                val s = ByteArray(4)
                buf.get(s)
                syncSafeInt(s, 0)
            } else {
                buf.int
            }
            buf.short // flags
            if (frameSize <= 0 || frameSize > buf.remaining()) break
            val payload = ByteArray(frameSize)
            buf.get(payload)
            result.add(frameId to payload)
        }
        return result
    }

    private fun buildId3TextFrameData(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(1) // UTF-16 with BOM
        out.write(0xFF)
        out.write(0xFE)
        out.write(text.toByteArray(Charsets.UTF_16LE))
        return out.toByteArray()
    }

    private fun buildId3TxxxFrameData(description: String, value: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(1) // UTF-16 with BOM
        out.write(0xFF); out.write(0xFE)
        out.write(description.toByteArray(Charsets.UTF_16LE))
        out.write(0); out.write(0)
        out.write(0xFF); out.write(0xFE)
        out.write(value.toByteArray(Charsets.UTF_16LE))
        return out.toByteArray()
    }

    private fun buildId3UsltOrCommFrameData(body: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(1) // UTF-16 with BOM
        out.write("und".toByteArray(Charsets.US_ASCII))
        // Empty description terminated by UTF-16 NUL
        out.write(0xFF); out.write(0xFE); out.write(0); out.write(0)
        out.write(0xFF); out.write(0xFE)
        out.write(body.toByteArray(Charsets.UTF_16LE))
        return out.toByteArray()
    }

    private fun buildId3ApicFrameData(coverBytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0) // ISO-8859-1
        out.write(detectImageMimeType(coverBytes).toByteArray(Charsets.US_ASCII))
        out.write(0) // NUL
        out.write(3) // Cover (front)
        out.write(0) // empty description NUL
        out.write(coverBytes)
        return out.toByteArray()
    }

    private fun extractTxxxKey(frameData: ByteArray): String? = extractTxxxKeyValue(frameData)?.first

    private fun extractTxxxKeyValue(frameData: ByteArray): Pair<String, String>? {
        if (frameData.size <= 2) return null
        val enc = frameData[0].toInt() and 0xFF
        val sepStart = findNullTerminatorIndex(frameData, 1, enc)
        if (sepStart <= 1 || sepStart >= frameData.size) return null
        val key = decodeId3Text(frameData, 1, sepStart - 1, enc).trim('\u0000', ' ')
        val valStart = if (enc == 1 || enc == 2) sepStart + 2 else sepStart + 1
        if (valStart >= frameData.size) return null
        val value = decodeId3Text(frameData, valStart, frameData.size - valStart, enc).trim('\u0000', ' ')
        return if (key.isNotBlank()) key to value else null
    }

    // =========================================================================
    // 6. M4A / MP4 ISO BMFF 容器读写（含 stco/co64 偏移自动修正）
    // =========================================================================

    private data class Mp4AtomSpan(
        val type: String,
        val offset: Long,
        val size: Long,
        val headerSize: Int
    )

    private fun rewriteMp4File(
        srcFile: File,
        dstFile: File,
        metadata: EmbeddedNcmMetadata,
        coverBytes: ByteArray?
    ): Boolean {
        val totalLen = srcFile.length()
        if (totalLen < 16L) return false
        val topAtoms = mutableListOf<Mp4AtomSpan>()
        RandomAccessFile(srcFile, "r").use { raf ->
            var pos = 0L
            while (pos + 8L <= totalLen) {
                raf.seek(pos)
                val size32 = raf.readInt().toLong() and 0xFFFFFFFFL
                val typeBytes = ByteArray(4)
                raf.readFully(typeBytes)
                val type = String(typeBytes, Charsets.ISO_8859_1)
                val (atomSize, hdrSize) = when (size32) {
                    0L -> (totalLen - pos) to 8
                    1L -> {
                        if (pos + 16L > totalLen) return false
                        raf.readLong() to 16
                    }
                    else -> size32 to 8
                }
                if (atomSize < hdrSize || pos + atomSize > totalLen) return false
                topAtoms.add(Mp4AtomSpan(type, pos, atomSize, hdrSize))
                pos += atomSize
            }

            val moovAtom = topAtoms.firstOrNull { it.type == "moov" } ?: return false
            if (moovAtom.size > MAX_TAG_READ_BYTES) return false
            val oldMoov = ByteArray(moovAtom.size.toInt())
            raf.seek(moovAtom.offset)
            raf.readFully(oldMoov)

            val ilstAtom = buildMp4IlstAtom(metadata, coverBytes)
            val metaAtom = buildMp4MetaAtom(ilstAtom)
            val newUdta = buildMp4Atom("udta", metaAtom)

            // 重建 moov：保留除旧 udta 外的所有子 atom，再追加新 udta
            val moovChildrenOut = ByteArrayOutputStream()
            forEachChildAtom(oldMoov, moovAtom.headerSize, oldMoov.size) { childType, childStart, childEnd, _ ->
                if (childType != "udta") {
                    moovChildrenOut.write(oldMoov, childStart, childEnd - childStart)
                }
            }
            moovChildrenOut.write(newUdta)
            val newMoov = buildMp4Atom("moov", moovChildrenOut.toByteArray())

            val mdatAtom = topAtoms.firstOrNull { it.type == "mdat" }
            val moovBeforeMdat = mdatAtom != null && moovAtom.offset < mdatAtom.offset
            val delta = newMoov.size.toLong() - moovAtom.size
            if (moovBeforeMdat && delta != 0L) {
                adjustMp4ChunkOffsets(newMoov, 8, newMoov.size, delta)
            }

            FileOutputStream(dstFile).use { out ->
                for (atom in topAtoms) {
                    if (atom === moovAtom) {
                        out.write(newMoov)
                    } else {
                        raf.seek(atom.offset)
                        copyRange(raf, out, atom.size)
                    }
                }
                out.flush()
            }
            return true
        }
    }

    private fun parseMp4NcmMetadata(stream: InputStream): EmbeddedNcmMetadata? {
        val tagMap = mutableMapOf<String, String>()
        val artistEntries = mutableListOf<String>()

        // 流式扫描顶层 atom，仅加载 moov 到内存（忽略大体积 mdat）
        var guard = 0
        while (guard++ < 64) {
            val hdr = ByteArray(8)
            if (readFullyUpTo(stream, hdr, 8) < 8) break
            val size32 = ByteBuffer.wrap(hdr, 0, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
            val type = String(hdr, 4, 4, Charsets.ISO_8859_1)
            val (payloadSize, valid) = when (size32) {
                0L -> return null
                1L -> {
                    val ext = ByteArray(8)
                    if (readFullyUpTo(stream, ext, 8) < 8) return null
                    val extSize = ByteBuffer.wrap(ext).order(ByteOrder.BIG_ENDIAN).long
                    (extSize - 16L) to (extSize >= 16L)
                }
                else -> (size32 - 8L) to (size32 >= 8L)
            }
            if (!valid || payloadSize < 0L) break

            if (type == "moov" && payloadSize <= MAX_TAG_READ_BYTES) {
                val moovPayload = ByteArray(payloadSize.toInt())
                if (readFullyUpTo(stream, moovPayload, moovPayload.size) < moovPayload.size) break
                extractMp4TagsFromMoov(moovPayload, tagMap, artistEntries)
                break
            } else {
                skipFully(stream, payloadSize)
            }
        }
        return assembleMetadataFromTagMap(tagMap, artistEntries)
    }

    private fun parseMp4CoverBytes(stream: InputStream): ByteArray? {
        var guard = 0
        while (guard++ < 64) {
            val hdr = ByteArray(8)
            if (readFullyUpTo(stream, hdr, 8) < 8) break
            val size32 = ByteBuffer.wrap(hdr, 0, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
            val type = String(hdr, 4, 4, Charsets.ISO_8859_1)
            val (payloadSize, valid) = when (size32) {
                0L -> return null
                1L -> {
                    val ext = ByteArray(8)
                    if (readFullyUpTo(stream, ext, 8) < 8) return null
                    val extSize = ByteBuffer.wrap(ext).order(ByteOrder.BIG_ENDIAN).long
                    (extSize - 16L) to (extSize >= 16L)
                }
                else -> (size32 - 8L) to (size32 >= 8L)
            }
            if (!valid || payloadSize < 0L) break

            if (type == "moov" && payloadSize <= MAX_TAG_READ_BYTES) {
                val moovPayload = ByteArray(payloadSize.toInt())
                if (readFullyUpTo(stream, moovPayload, moovPayload.size) < moovPayload.size) break
                var foundCover: ByteArray? = null
                forEachChildAtom(moovPayload, 0, moovPayload.size) { t1, s1, e1, h1 ->
                    if (t1 == "udta" && foundCover == null) {
                        forEachChildAtom(moovPayload, s1 + h1, e1) { t2, s2, e2, h2 ->
                            if (t2 == "meta" && foundCover == null) {
                                val metaBodyStart = s2 + h2 + 4
                                if (metaBodyStart < e2) {
                                    forEachChildAtom(moovPayload, metaBodyStart, e2) { t3, s3, e3, h3 ->
                                        if (t3 == "ilst" && foundCover == null) {
                                            forEachChildAtom(moovPayload, s3 + h3, e3) { itemType, s4, e4, h4 ->
                                                if (itemType == "covr" && foundCover == null) {
                                                    forEachChildAtom(moovPayload, s4 + h4, e4) { subType, ss, se, sh ->
                                                        if (subType == "data" && foundCover == null) {
                                                            val imgStart = ss + sh + 8
                                                            if (imgStart < se && se - imgStart <= MAX_COVER_BYTES) {
                                                                val bytes = moovPayload.copyOfRange(imgStart, se)
                                                                if (LocalMediaMetadataHelper.isValidImageHeader(bytes)) {
                                                                    foundCover = bytes
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                return foundCover
            } else {
                skipFully(stream, payloadSize)
            }
        }
        return null
    }

    private fun extractMp4TagsFromMoov(
        moovPayload: ByteArray,
        tagMap: MutableMap<String, String>,
        artistEntries: MutableList<String>
    ) {
        forEachChildAtom(moovPayload, 0, moovPayload.size) { t1, s1, e1, h1 ->
            if (t1 == "udta") {
                forEachChildAtom(moovPayload, s1 + h1, e1) { t2, s2, e2, h2 ->
                    if (t2 == "meta") {
                        val metaBodyStart = s2 + h2 + 4 // skip 4-byte version+flags
                        if (metaBodyStart < e2) {
                            forEachChildAtom(moovPayload, metaBodyStart, e2) { t3, s3, e3, h3 ->
                                if (t3 == "ilst") {
                                    parseMp4Ilst(moovPayload, s3 + h3, e3, tagMap, artistEntries)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun parseMp4Ilst(
        buf: ByteArray,
        start: Int,
        end: Int,
        tagMap: MutableMap<String, String>,
        artistEntries: MutableList<String>
    ) {
        forEachChildAtom(buf, start, end) { itemType, s, e, h ->
            if (itemType == "----") {
                var name = ""
                var value = ""
                forEachChildAtom(buf, s + h, e) { subType, ss, se, sh ->
                    val payloadStart = ss + sh + 4 // fullbox version+flags
                    when (subType) {
                        "name" -> if (payloadStart < se) {
                            name = String(buf, payloadStart, se - payloadStart, Charsets.UTF_8).trim()
                        }
                        "data" -> {
                            val textStart = ss + sh + 8 // data header: type(4)+locale(4)
                            if (textStart < se) {
                                value = String(buf, textStart, se - textStart, Charsets.UTF_8).trim()
                            }
                        }
                    }
                }
                if (name.isNotBlank() && value.isNotBlank()) {
                    tagMap[name.uppercase()] = value
                }
            } else {
                var value = ""
                forEachChildAtom(buf, s + h, e) { subType, ss, se, sh ->
                    if (subType == "data") {
                        val textStart = ss + sh + 8
                        if (textStart < se) {
                            value = String(buf, textStart, se - textStart, Charsets.UTF_8).trim()
                        }
                    }
                }
                if (value.isNotBlank()) {
                    when (itemType) {
                        "\u00A9nam" -> tagMap["TITLE"] = value
                        "\u00A9ART" -> {
                            tagMap["ARTIST"] = value
                            artistEntries.add(value)
                        }
                        "\u00A9alb" -> tagMap["ALBUM"] = value
                        "\u00A9lyr" -> tagMap["LYRICS"] = value
                        "\u00A9cmt" -> tagMap["DESCRIPTION"] = value
                    }
                }
            }
        }
    }

    private fun buildMp4IlstAtom(metadata: EmbeddedNcmMetadata, coverBytes: ByteArray?): ByteArray {
        val out = ByteArrayOutputStream()
        fun addTextAtom(fourcc: String, value: String) {
            if (value.isBlank()) return
            val dataBody = ByteArrayOutputStream().apply {
                write(byteArrayOf(0, 0, 0, 1, 0, 0, 0, 0)) // UTF-8 type=1, locale=0
                write(value.toByteArray(Charsets.UTF_8))
            }.toByteArray()
            out.write(buildMp4Atom(fourcc, buildMp4Atom("data", dataBody)))
        }
        fun addFreeform(key: String, value: String) {
            if (value.isBlank()) return
            val meanAtom = buildMp4Atom("mean", ByteArray(4) + MP4_FREEFORM_MEAN.toByteArray(Charsets.UTF_8))
            val nameAtom = buildMp4Atom("name", ByteArray(4) + key.toByteArray(Charsets.UTF_8))
            val dataAtom = buildMp4Atom(
                "data",
                byteArrayOf(0, 0, 0, 1, 0, 0, 0, 0) + value.toByteArray(Charsets.UTF_8)
            )
            out.write(buildMp4Atom("----", meanAtom + nameAtom + dataAtom))
        }

        addTextAtom("\u00A9nam", metadata.title)
        addTextAtom("\u00A9ART", metadata.artistDisplay)
        addTextAtom("\u00A9alb", metadata.album)
        metadata.lyrics?.let { addTextAtom("\u00A9lyr", it) }
        if (metadata.songId > 0L) {
            addTextAtom("\u00A9cmt", encode163Key(metadata, format = "m4a"))
            addFreeform(TAG_NCM_SONG_ID, metadata.songId.toString())
        }
        if (metadata.albumId > 0L) addFreeform(TAG_NCM_ALBUM_ID, metadata.albumId.toString())
        val artistIdsCsv = metadata.artists.mapNotNull { it.id.takeIf { id -> id > 0L } }.joinToString(",")
        if (artistIdsCsv.isNotBlank()) addFreeform(TAG_NCM_ARTIST_IDS, artistIdsCsv)
        if (metadata.artists.isNotEmpty()) addFreeform(TAG_NCM_ARTISTS_JSON, json.encodeToString(metadata.artists))
        metadata.coverUrl?.let { addFreeform(TAG_NCM_COVER_URL, it) }
        if (metadata.durationMs > 0L) addFreeform(TAG_NCM_DURATION_MS, metadata.durationMs.toString())
        metadata.translatedLyrics?.let { addFreeform(TAG_NCM_TLYRICS, it) }

        if (coverBytes != null) {
            val isPng = coverBytes.size >= 4 &&
                (coverBytes[0].toInt() and 0xFF) == 0x89 &&
                (coverBytes[1].toInt() and 0xFF) == 0x50
            val typeIndicator: Byte = if (isPng) 14 else 13 // 14 = PNG, 13 = JPEG
            val dataAtom = buildMp4Atom(
                "data",
                byteArrayOf(0, 0, 0, typeIndicator, 0, 0, 0, 0) + coverBytes
            )
            out.write(buildMp4Atom("covr", dataAtom))
        }
        return buildMp4Atom("ilst", out.toByteArray())
    }

    private fun buildMp4MetaAtom(ilstAtom: ByteArray): ByteArray {
        // hdlr box for Apple metadata handler ("mdir" / "appl")
        val hdlrPayload = ByteArrayOutputStream().apply {
            write(ByteArray(4)) // version+flags
            write(ByteArray(4)) // pre_defined
            write("mdir".toByteArray(Charsets.ISO_8859_1))
            write("appl".toByteArray(Charsets.ISO_8859_1))
            write(ByteArray(8)) // reserved
            write(0) // empty name
        }.toByteArray()
        val hdlrAtom = buildMp4Atom("hdlr", hdlrPayload)
        return buildMp4Atom("meta", ByteArray(4) + hdlrAtom + ilstAtom)
    }

    private fun buildMp4Atom(type: String, payload: ByteArray): ByteArray {
        val total = 8 + payload.size
        val out = ByteArray(total)
        out[0] = ((total ushr 24) and 0xFF).toByte()
        out[1] = ((total ushr 16) and 0xFF).toByte()
        out[2] = ((total ushr 8) and 0xFF).toByte()
        out[3] = (total and 0xFF).toByte()
        val typeBytes = type.toByteArray(Charsets.ISO_8859_1)
        System.arraycopy(typeBytes, 0, out, 4, 4)
        System.arraycopy(payload, 0, out, 8, payload.size)
        return out
    }

    private fun adjustMp4ChunkOffsets(buf: ByteArray, start: Int, end: Int, delta: Long) {
        val containerTypes = setOf("moov", "trak", "mdia", "minf", "stbl")
        forEachChildAtom(buf, start, end) { type, s, e, h ->
            when {
                type in containerTypes -> adjustMp4ChunkOffsets(buf, s + h, e, delta)
                type == "stco" -> {
                    val countOffset = s + h + 4
                    if (countOffset + 4 <= e) {
                        val bb = ByteBuffer.wrap(buf).order(ByteOrder.BIG_ENDIAN)
                        val count = bb.getInt(countOffset)
                        var entryPos = countOffset + 4
                        for (i in 0 until count) {
                            if (entryPos + 4 > e) break
                            val oldVal = bb.getInt(entryPos).toLong() and 0xFFFFFFFFL
                            val newVal = (oldVal + delta).coerceAtLeast(0L)
                            bb.putInt(entryPos, newVal.toInt())
                            entryPos += 4
                        }
                    }
                }
                type == "co64" -> {
                    val countOffset = s + h + 4
                    if (countOffset + 4 <= e) {
                        val bb = ByteBuffer.wrap(buf).order(ByteOrder.BIG_ENDIAN)
                        val count = bb.getInt(countOffset)
                        var entryPos = countOffset + 4
                        for (i in 0 until count) {
                            if (entryPos + 8 > e) break
                            val oldVal = bb.getLong(entryPos)
                            val newVal = (oldVal + delta).coerceAtLeast(0L)
                            bb.putLong(entryPos, newVal)
                            entryPos += 8
                        }
                    }
                }
            }
        }
    }

    private inline fun forEachChildAtom(
        buf: ByteArray,
        start: Int,
        end: Int,
        action: (type: String, atomStart: Int, atomEnd: Int, headerSize: Int) -> Unit
    ) {
        var pos = start
        val bb = ByteBuffer.wrap(buf).order(ByteOrder.BIG_ENDIAN)
        while (pos + 8 <= end) {
            val size32 = bb.getInt(pos).toLong() and 0xFFFFFFFFL
            val type = String(buf, pos + 4, 4, Charsets.ISO_8859_1)
            val (atomSize, hdrSize) = when (size32) {
                0L -> (end - pos).toLong() to 8
                1L -> {
                    if (pos + 16 > end) break
                    bb.getLong(pos + 8) to 16
                }
                else -> size32 to 8
            }
            if (atomSize < hdrSize || pos + atomSize > end) break
            action(type, pos, (pos + atomSize).toInt(), hdrSize)
            pos += atomSize.toInt()
        }
    }

    // =========================================================================
    // 7. 公共组装、网络封面拉取与工具方法
    // =========================================================================

    private fun appendManagedComments(
        target: MutableList<Pair<String, String>>,
        metadata: EmbeddedNcmMetadata,
        format: String
    ) {
        if (metadata.title.isNotBlank()) target.add("TITLE" to metadata.title)
        if (metadata.artists.isNotEmpty()) {
            target.add("ARTIST" to metadata.artistDisplay)
        }
        if (metadata.album.isNotBlank()) target.add("ALBUM" to metadata.album)
        if (!metadata.lyrics.isNullOrBlank()) target.add("LYRICS" to metadata.lyrics)
        if (metadata.songId > 0L) {
            target.add("DESCRIPTION" to encode163Key(metadata, format))
            target.add(TAG_NCM_SONG_ID to metadata.songId.toString())
        }
        if (metadata.albumId > 0L) target.add(TAG_NCM_ALBUM_ID to metadata.albumId.toString())
        val artistIdsCsv = metadata.artists.mapNotNull { it.id.takeIf { id -> id > 0L } }.joinToString(",")
        if (artistIdsCsv.isNotBlank()) target.add(TAG_NCM_ARTIST_IDS to artistIdsCsv)
        if (metadata.artists.isNotEmpty()) target.add(TAG_NCM_ARTISTS_JSON to json.encodeToString(metadata.artists))
        if (!metadata.coverUrl.isNullOrBlank()) target.add(TAG_NCM_COVER_URL to metadata.coverUrl)
        if (metadata.durationMs > 0L) target.add(TAG_NCM_DURATION_MS to metadata.durationMs.toString())
        if (!metadata.translatedLyrics.isNullOrBlank()) target.add(TAG_NCM_TLYRICS to metadata.translatedLyrics)
    }

    private fun assembleMetadataFromTagMap(
        tagMap: Map<String, String>,
        artistEntries: List<String>
    ): EmbeddedNcmMetadata? {
        val from163 = tagMap["DESCRIPTION"]?.let { decode163Key(it) }
        val explicitSongId = tagMap[TAG_NCM_SONG_ID]?.trim()?.toLongOrNull()?.takeIf { it > 0L }
        val songId = explicitSongId ?: from163?.songId ?: return null
        if (songId <= 0L) return null

        val explicitArtists: List<NcmArtistBrief> = tagMap[TAG_NCM_ARTISTS_JSON]?.let { raw ->
            runCatching { json.decodeFromString<List<NcmArtistBrief>>(raw) }.getOrNull()
        }?.filter { it.name.isNotBlank() }.orEmpty()

        val resolvedArtists = when {
            explicitArtists.isNotEmpty() -> explicitArtists
            from163 != null && from163.artists.isNotEmpty() -> from163.artists
            else -> {
                val names = artistEntries.flatMap { it.split('/', ',') }
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                val ids = tagMap[TAG_NCM_ARTIST_IDS]
                    ?.split(',')
                    ?.mapNotNull { it.trim().toLongOrNull() }
                    .orEmpty()
                names.mapIndexed { index, name ->
                    NcmArtistBrief(id = ids.getOrNull(index) ?: 0L, name = name)
                }
            }
        }

        val title = tagMap["TITLE"]?.takeIf { it.isNotBlank() } ?: from163?.title.orEmpty()
        val album = tagMap["ALBUM"]?.takeIf { it.isNotBlank() } ?: from163?.album.orEmpty()
        val albumId = tagMap[TAG_NCM_ALBUM_ID]?.trim()?.toLongOrNull()?.takeIf { it > 0L }
            ?: from163?.albumId
            ?: 0L
        val coverUrl = tagMap[TAG_NCM_COVER_URL]?.takeIf { it.isNotBlank() } ?: from163?.coverUrl
        val durationMs = tagMap[TAG_NCM_DURATION_MS]?.trim()?.toLongOrNull()?.takeIf { it > 0L }
            ?: from163?.durationMs
            ?: 0L
        val lyrics = (tagMap["LYRICS"] ?: tagMap["UNSYNCEDLYRICS"])?.takeIf { it.isNotBlank() }
        val translatedLyrics = tagMap[TAG_NCM_TLYRICS]?.takeIf { it.isNotBlank() }

        return EmbeddedNcmMetadata(
            songId = songId,
            title = title,
            artists = resolvedArtists,
            album = album,
            albumId = albumId,
            coverUrl = coverUrl,
            durationMs = durationMs,
            lyrics = lyrics,
            translatedLyrics = translatedLyrics
        )
    }

    private fun fetchCoverImageBytes(url: String, httpClient: OkHttpClient): ByteArray? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "AmePlayer/1.0")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body ?: return@runCatching null
                val bytes = readBytesLimited(body.byteStream(), MAX_COVER_BYTES)
                bytes.takeIf { LocalMediaMetadataHelper.isValidImageHeader(it) }
            }
        }.getOrNull()
    }

    private enum class ContainerKind { FLAC, MP3, MP4, UNSUPPORTED }

    private fun detectContainerKind(header: ByteArray, read: Int, extension: String): ContainerKind {
        if (read >= 4 &&
            header[0] == 'f'.code.toByte() && header[1] == 'L'.code.toByte() &&
            header[2] == 'a'.code.toByte() && header[3] == 'C'.code.toByte()
        ) {
            return ContainerKind.FLAC
        }
        if (read >= 8 &&
            header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()
        ) {
            return ContainerKind.MP4
        }
        if (read >= 3 &&
            header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() && header[2] == '3'.code.toByte()
        ) {
            return ContainerKind.MP3
        }
        if (read >= 2 &&
            (header[0].toInt() and 0xFF) == 0xFF &&
            (header[1].toInt() and 0xE0) == 0xE0
        ) {
            return ContainerKind.MP3
        }
        return when (extension.lowercase()) {
            "flac" -> ContainerKind.FLAC
            "mp3" -> ContainerKind.MP3
            "m4a", "mp4" -> ContainerKind.MP4
            else -> ContainerKind.UNSUPPORTED
        }
    }

    private fun detectImageMimeType(bytes: ByteArray): String {
        if (bytes.size >= 8 &&
            (bytes[0].toInt() and 0xFF) == 0x89 &&
            (bytes[1].toInt() and 0xFF) == 0x50 &&
            (bytes[2].toInt() and 0xFF) == 0x4E &&
            (bytes[3].toInt() and 0xFF) == 0x47
        ) {
            return "image/png"
        }
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte()
        ) {
            return "image/webp"
        }
        return "image/jpeg"
    }

    private fun syncSafeInt(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0x7F) shl 21) or
            ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
            ((bytes[offset + 2].toInt() and 0x7F) shl 7) or
            (bytes[offset + 3].toInt() and 0x7F)
    }

    private fun encodeSyncSafeInt(value: Int): ByteArray {
        return byteArrayOf(
            ((value ushr 21) and 0x7F).toByte(),
            ((value ushr 14) and 0x7F).toByte(),
            ((value ushr 7) and 0x7F).toByte(),
            (value and 0x7F).toByte()
        )
    }

    private fun decodeId3StringAfterDescriptor(data: ByteArray, start: Int, encoding: Int): String? {
        val sep = findNullTerminatorIndex(data, start, encoding)
        val bodyStart = if (encoding == 1 || encoding == 2) sep + 2 else sep + 1
        if (bodyStart >= data.size) return null
        return decodeId3Text(data, bodyStart, data.size - bodyStart, encoding).trim('\u0000', ' ').takeIf { it.isNotBlank() }
    }

    private fun findNullTerminatorIndex(data: ByteArray, start: Int, encoding: Int): Int {
        var pos = start
        if (encoding == 1 || encoding == 2) {
            while (pos + 1 < data.size) {
                if (data[pos].toInt() == 0 && data[pos + 1].toInt() == 0) return pos
                pos += 2
            }
            return data.size
        }
        while (pos < data.size && data[pos].toInt() != 0) pos++
        return pos
    }

    private fun decodeId3Text(data: ByteArray, offset: Int, length: Int, encoding: Int): String {
        if (length <= 0 || offset >= data.size) return ""
        val safeLen = minOf(length, data.size - offset)
        val charset = when (encoding) {
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }
        return String(data, offset, safeLen, charset)
    }

    private fun readFullyUpTo(stream: InputStream, dst: ByteArray, count: Int): Int {
        var total = 0
        while (total < count) {
            val n = stream.read(dst, total, count - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun skipFully(stream: InputStream, count: Long) {
        var remaining = count
        val discard = ByteArray(4096)
        while (remaining > 0L) {
            val skipped = stream.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val r = stream.read(discard, 0, minOf(remaining, discard.size.toLong()).toInt())
                if (r <= 0) break
                remaining -= r.toLong()
            }
        }
    }

    private fun copyRange(raf: RandomAccessFile, out: FileOutputStream, length: Long) {
        var remaining = length
        val buf = ByteArray(32 * 1024)
        while (remaining > 0L) {
            val toRead = minOf(remaining, buf.size.toLong()).toInt()
            val n = raf.read(buf, 0, toRead)
            if (n <= 0) break
            out.write(buf, 0, n)
            remaining -= n.toLong()
        }
    }

    private fun readBytesLimited(stream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val n = stream.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }
}
