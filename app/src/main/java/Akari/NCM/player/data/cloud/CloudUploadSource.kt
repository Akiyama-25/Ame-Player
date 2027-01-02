package Akari.NCM.player.data.cloud

import Akari.NCM.player.core.AudioFormat
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.cloud.CloudUploadMetadata
import Akari.NCM.player.data.LocalAudioFileInspector
import Akari.NCM.player.data.NcmDataSource
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

internal data class PreparedUploadStream(
    val md5: String,
    val contentLength: Long,
    val metadata: CloudUploadMetadata
)

internal interface CloudUploadSource {
    val key: String
    val displayName: String
    val isNcmCandidate: Boolean

    fun prepareStream(): PreparedUploadStream
    fun openUploadStream(): InputStream
}

/**
 * Pure streaming RC4 decryptor wrapping any sequential [InputStream] positioned immediately
 * after the NCM header (as left by [NcmDataSource.parseHeaderStatic]).
 */
internal class SequentialNcmDecryptingInputStream(
    private val delegate: InputStream,
    private val keyBox: IntArray
) : InputStream() {
    private var position: Long = 0L

    override fun read(): Int {
        val raw = delegate.read()
        if (raw < 0) return -1
        val out = raw xor keyBox[(position and 0xff).toInt()]
        position++
        return out
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val readCount = delegate.read(b, off, len)
        if (readCount <= 0) return readCount
        for (i in 0 until readCount) {
            val keyIdx = ((position + i) and 0xff).toInt()
            b[off + i] = ((b[off + i].toInt() and 0xff) xor keyBox[keyIdx]).toByte()
        }
        position += readCount
        return readCount
    }

    override fun close() {
        delegate.close()
    }
}

internal object CloudStreamHasher {
    private val NCM_MAGIC = byteArrayOf(67, 84, 69, 78, 70, 68, 65, 77) // "CTENFDAM"
    private const val BUFFER_SIZE = 16 * 1024

    fun hasNcmMagic(stream: InputStream): Boolean {
        val buf = ByteArray(8)
        var offset = 0
        while (offset < 8) {
            val r = stream.read(buf, offset, 8 - offset)
            if (r <= 0) return false
            offset += r
        }
        return buf.contentEquals(NCM_MAGIC)
    }

    /**
     * Opens a streaming decrypted InputStream for an NCM stream alongside parsed header info.
     * Caller owns and must close the returned InputStream.
     */
    fun openNcmDecryptedStream(rawStream: InputStream): Pair<NcmDataSource.HeaderResult, InputStream> {
        val buffered = if (rawStream is BufferedInputStream) rawStream else BufferedInputStream(rawStream, BUFFER_SIZE)
        val header = NcmDataSource.parseHeaderStatic(buffered)
        return header to SequentialNcmDecryptingInputStream(buffered, header.keyBox)
    }

    /**
     * Computes lowercase hex MD5 and exact byte count in a single streaming pass (no full-file RAM buffering).
     */
    fun computeMd5AndLength(stream: InputStream): Pair<String, Long> {
        val md = MessageDigest.getInstance("MD5")
        val buf = ByteArray(BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            md.update(buf, 0, read)
            total += read
        }
        val hex = md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return hex to total
    }

    fun mimeTypeForExtension(ext: String): String = when (ext.lowercase()) {
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "m4a", "mp4", "aac" -> "audio/mp4"
        "ogg", "opus" -> "audio/ogg"
        "ape" -> "audio/ape"
        "wma" -> "audio/x-ms-wma"
        else -> "audio/mpeg"
    }
}

/**
 * Android URI-backed upload source supporting both standard audio files and transparent
 * streaming NCM decryption (never writes unencrypted temp copies or loads full audio into RAM).
 */
internal class AndroidUriCloudUploadSource(
    private val context: Context,
    private val uri: Uri,
    private val knownTitle: String? = null,
    private val knownArtist: String? = null,
    private val knownAlbum: String? = null,
    private val forceNcm: Boolean = false
) : CloudUploadSource {

    private val rawFileName: String by lazy {
        resolveDisplayName(context, uri)
            ?: knownTitle?.takeIf { it.isNotBlank() }?.let { if (forceNcm) "$it.ncm" else "$it.mp3" }
            ?: "audio_${System.currentTimeMillis()}.mp3"
    }

    @Volatile
    private var detectedAsNcm: Boolean? = null

    override val key: String = uri.toString()

    override val displayName: String
        get() = knownTitle?.takeIf { it.isNotBlank() } ?: rawFileName.substringBeforeLast('.', rawFileName)

    override val isNcmCandidate: Boolean
        get() = forceNcm || rawFileName.endsWith(".ncm", ignoreCase = true)

    private fun openRawInputStream(): InputStream {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val path = uri.path ?: throw IOException("无效的文件路径")
            return FileInputStream(File(path))
        }
        return context.contentResolver.openInputStream(uri)
            ?: throw IOException("无法读取音频文件: $rawFileName")
    }

    private fun detectIsNcm(): Boolean {
        detectedAsNcm?.let { return it }
        val isMagicNcm = runCatching {
            openRawInputStream().use { CloudStreamHasher.hasNcmMagic(it) }
        }.getOrDefault(false)
        val result = isMagicNcm || (forceNcm && rawFileName.endsWith(".ncm", ignoreCase = true))
        detectedAsNcm = result
        return result
    }

    override fun prepareStream(): PreparedUploadStream {
        val isNcm = detectIsNcm()
        return if (isNcm) {
            prepareNcmStream()
        } else {
            preparePlainAudioStream()
        }
    }

    private fun prepareNcmStream(): PreparedUploadStream {
        val (header, decryptedStream) = openRawInputStream().let { raw ->
            try {
                CloudStreamHasher.openNcmDecryptedStream(raw)
            } catch (e: Exception) {
                runCatching { raw.close() }
                throw IOException("NCM 文件头解析失败: ${e.message}", e)
            }
        }
        val (md5, decryptedSize) = decryptedStream.use { CloudStreamHasher.computeMd5AndLength(it) }
        if (decryptedSize <= 0L) {
            throw IOException("NCM 解密后音频数据为空")
        }

        val realExt = when (header.format) {
            AudioFormat.FLAC -> "flac"
            AudioFormat.MP3 -> "mp3"
        }
        val baseStem = rawFileName.substringBeforeLast('.', rawFileName)
        val uploadFileName = "$baseStem.$realExt"
        val title = header.metadata.musicName.takeIf { it.isNotBlank() && it != "Unknown" }
            ?: knownTitle?.takeIf { it.isNotBlank() }
            ?: baseStem
        val artist = header.metadata.artists.filter { it.isNotBlank() }.joinToString("/")
            .ifBlank { knownArtist.orEmpty() }
            .ifBlank { "未知艺术家" }
        val album = header.metadata.album.ifBlank { knownAlbum.orEmpty() }.ifBlank { "未知专辑" }
        val bitrateBps = if (header.format == AudioFormat.FLAC) 999_000 else 320_000

        return PreparedUploadStream(
            md5 = md5,
            contentLength = decryptedSize,
            metadata = CloudUploadMetadata(
                title = title,
                artist = artist,
                album = album,
                bitrateBps = bitrateBps,
                uploadFileName = uploadFileName,
                extension = realExt,
                mimeType = CloudStreamHasher.mimeTypeForExtension(realExt),
                isNcmDecrypted = true
            )
        )
    }

    private fun preparePlainAudioStream(): PreparedUploadStream {
        val (md5, size) = openRawInputStream().use { CloudStreamHasher.computeMd5AndLength(it) }
        if (size <= 0L) {
            throw IOException("音频文件为空或不可读")
        }

        val ext = rawFileName.substringAfterLast('.', "").lowercase()
            .takeIf { it in setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "ape", "wma", "alac") }
            ?: "mp3"
        val baseStem = rawFileName.substringBeforeLast('.', rawFileName)

        var tagTitle: String? = null
        var tagArtist: String? = null
        var tagAlbum: String? = null
        var bitrateBps = 0

        runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                tagTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim()?.takeIf { it.isNotEmpty() }
                tagArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.trim()?.takeIf { it.isNotEmpty() }
                tagAlbum = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim()?.takeIf { it.isNotEmpty() }
                bitrateBps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0
            } finally {
                runCatching { retriever.release() }
            }
        }

        if (bitrateBps <= 0) {
            val inspected = runCatching {
                LocalAudioFileInspector.inspectUri(context, uri, isNcm = false)
            }.getOrNull()
            if (inspected != null && inspected.bitrateKbps > 0) {
                bitrateBps = inspected.bitrateKbps * 1000
            }
        }
        if (bitrateBps <= 0) {
            bitrateBps = if (ext in setOf("flac", "wav", "ape", "alac")) 999_000 else 320_000
        }

        return PreparedUploadStream(
            md5 = md5,
            contentLength = size,
            metadata = CloudUploadMetadata(
                title = tagTitle ?: knownTitle?.takeIf { it.isNotBlank() } ?: baseStem,
                artist = tagArtist ?: knownArtist?.takeIf { it.isNotBlank() } ?: "未知艺术家",
                album = tagAlbum ?: knownAlbum?.takeIf { it.isNotBlank() } ?: "未知专辑",
                bitrateBps = bitrateBps,
                uploadFileName = rawFileName,
                extension = ext,
                mimeType = CloudStreamHasher.mimeTypeForExtension(ext),
                isNcmDecrypted = false
            )
        )
    }

    override fun openUploadStream(): InputStream {
        return if (detectIsNcm()) {
            val raw = openRawInputStream()
            try {
                CloudStreamHasher.openNcmDecryptedStream(raw).second
            } catch (e: Exception) {
                runCatching { raw.close() }
                throw e
            }
        } else {
            openRawInputStream()
        }
    }

    companion object {
        fun fromLocalMedia(context: Context, media: PlayableMedia.LocalNcm): AndroidUriCloudUploadSource {
            return AndroidUriCloudUploadSource(
                context = context,
                uri = Uri.parse(media.uri),
                knownTitle = media.title,
                knownArtist = media.artist,
                knownAlbum = media.album,
                forceNcm = media.isNcm
            )
        }

        private fun resolveDisplayName(context: Context, uri: Uri): String? {
            if (uri.scheme.equals("file", ignoreCase = true)) {
                return uri.path?.let { File(it).name }?.takeIf { it.isNotBlank() }
            }
            return runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) cursor.getString(idx)?.takeIf { it.isNotBlank() } else null
                        } else null
                    }
            }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        }
    }
}
