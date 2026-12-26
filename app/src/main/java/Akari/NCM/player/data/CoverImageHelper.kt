package Akari.NCM.player.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

data class SavedCoverInfo(
    val fileName: String,
    val width: Int,
    val height: Int,
    val displayPath: String
)

object CoverImageHelper {

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    /**
     * 解析最大分辨率（原始尺寸）的封面 URL：
     * - 对网易云 CDN（music.126.net）剥离 param / thumbnail / imageView 等缩放参数，并升级为 https；
     * - 对本地 file:// 与 content:// 直接返回原路径（已为完整内嵌/同目录原图）。
     */
    fun resolveMaxResolutionCoverUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (trimmed.startsWith("file://", ignoreCase = true) ||
            trimmed.startsWith("content://", ignoreCase = true)
        ) {
            return trimmed
        }
        val lower = trimmed.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return trimmed
        }
        val upgraded = if (lower.startsWith("http://") && lower.contains("music.126.net")) {
            "https://" + trimmed.substring("http://".length)
        } else {
            trimmed
        }
        if (!upgraded.lowercase().contains("music.126.net")) {
            return upgraded
        }

        val hashIdx = upgraded.indexOf('#')
        val fragment = if (hashIdx >= 0) upgraded.substring(hashIdx) else ""
        val withoutFragment = if (hashIdx >= 0) upgraded.substring(0, hashIdx) else upgraded
        val qIdx = withoutFragment.indexOf('?')
        if (qIdx < 0) {
            return upgraded
        }

        val base = withoutFragment.substring(0, qIdx)
        val rawQuery = withoutFragment.substring(qIdx + 1)
        val rawParams = rawQuery.split('&').filter { it.isNotBlank() }
        val hasImageViewResize = rawParams.any { entry ->
            val key = entry.substringBefore('=').lowercase()
            key == "imageview" || key == "thumbnail"
        }
        val keptParams = rawParams.filterNot { entry ->
            val key = entry.substringBefore('=').lowercase()
            key == "param" ||
                key == "thumbnail" ||
                key == "imageview" ||
                (hasImageViewResize && (key == "quality" || key == "type" || key == "interlace" || key == "enlarge"))
        }
        return if (keptParams.isEmpty()) {
            base + fragment
        } else {
            "$base?${keptParams.joinToString("&")}$fragment"
        }
    }

    /**
     * 根据文件魔数识别图片 MIME 类型与扩展名
     */
    fun detectImageFormat(bytes: ByteArray): Pair<String, String> {
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        ) {
            return "image/png" to "png"
        }
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() &&
            bytes[11] == 'P'.code.toByte()
        ) {
            return "image/webp" to "webp"
        }
        if (bytes.size >= 6 &&
            bytes[0] == 'G'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == '8'.code.toByte()
        ) {
            return "image/gif" to "gif"
        }
        if (bytes.size >= 2 &&
            bytes[0] == 'B'.code.toByte() &&
            bytes[1] == 'M'.code.toByte()
        ) {
            return "image/bmp" to "bmp"
        }
        return "image/jpeg" to "jpg"
    }

    fun buildCoverFileName(title: String?, artist: String?, extension: String): String {
        val cleanTitle = sanitizeFileSegment(title)
        val cleanArtist = sanitizeFileSegment(artist)
        val base = when {
            cleanTitle.isNotEmpty() && cleanArtist.isNotEmpty() -> "$cleanTitle - $cleanArtist"
            cleanTitle.isNotEmpty() -> cleanTitle
            else -> "AmePlayer_Cover_${System.currentTimeMillis()}"
        }.take(120).trimEnd('.', ' ')
        val finalBase = base.ifEmpty { "AmePlayer_Cover_${System.currentTimeMillis()}" }
        return "$finalBase.$extension"
    }

    private fun sanitizeFileSegment(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    suspend fun saveCoverToGallery(
        context: Context,
        coverUrl: String,
        title: String?,
        artist: String?
    ): Result<SavedCoverInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val maxResUrl = resolveMaxResolutionCoverUrl(coverUrl) ?: coverUrl
            val bytes = loadOriginalCoverBytes(context, maxResUrl, fallbackUrl = coverUrl)
            if (bytes.isEmpty()) {
                throw IOException("封面图片数据为空")
            }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val width = bounds.outWidth.coerceAtLeast(0)
            val height = bounds.outHeight.coerceAtLeast(0)

            val (mimeType, ext) = detectImageFormat(bytes)
            val fileName = buildCoverFileName(title, artist, ext)
            val displayPath = writeImageBytesToGallery(context, bytes, fileName, mimeType)

            SavedCoverInfo(
                fileName = fileName,
                width = width,
                height = height,
                displayPath = displayPath
            )
        }
    }

    private suspend fun loadOriginalCoverBytes(
        context: Context,
        primaryUrl: String,
        fallbackUrl: String?
    ): ByteArray {
        val candidates = listOfNotNull(
            primaryUrl.takeIf { it.isNotBlank() },
            fallbackUrl?.takeIf { it.isNotBlank() && it != primaryUrl }
        )
        var lastError: Throwable? = null
        for (candidate in candidates) {
            try {
                val loaded = readRawBytesFromSource(context, candidate)
                if (loaded != null && loaded.isNotEmpty()) {
                    return loaded
                }
            } catch (t: Throwable) {
                lastError = t
            }
        }

        // 兜底：通过 Coil 以原始尺寸加载 Bitmap 后无损导出
        for (candidate in candidates) {
            try {
                val request = ImageRequest.Builder(context)
                    .data(candidate)
                    .size(Size.ORIGINAL)
                    .allowHardware(false)
                    .build()
                val bitmap = (context.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap
                if (bitmap != null) {
                    val baos = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)
                    val encoded = baos.toByteArray()
                    if (encoded.isNotEmpty()) return encoded
                }
            } catch (t: Throwable) {
                lastError = t
            }
        }

        throw lastError ?: IOException("无法读取封面图片")
    }

    private fun readRawBytesFromSource(context: Context, sourceUrl: String): ByteArray? {
        return when {
            sourceUrl.startsWith("file://", ignoreCase = true) -> {
                val path = Uri.parse(sourceUrl).path ?: return null
                val file = File(path)
                if (file.exists() && file.canRead()) file.readBytes() else null
            }
            sourceUrl.startsWith("content://", ignoreCase = true) -> {
                context.contentResolver.openInputStream(Uri.parse(sourceUrl))?.use { it.readBytes() }
            }
            sourceUrl.startsWith("http://", ignoreCase = true) ||
                sourceUrl.startsWith("https://", ignoreCase = true) -> {
                val req = Request.Builder()
                    .url(sourceUrl)
                    .header("User-Agent", "Mozilla/5.0 (Android) AmePlayer")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("HTTP ${resp.code}")
                    }
                    resp.body?.bytes()
                }
            }
            else -> {
                val file = File(sourceUrl)
                if (file.exists() && file.canRead()) file.readBytes() else null
            }
        }
    }

    private fun writeImageBytesToGallery(
        context: Context,
        bytes: ByteArray,
        fileName: String,
        mimeType: String
    ): String {
        val relativeDir = "${Environment.DIRECTORY_PICTURES}/AmePlayer"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, relativeDir)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("无法创建相册图片条目")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: throw IOException("相册输出流不可用")
                val doneValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
                return relativeDir
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
        } else {
            @Suppress("DEPRECATION")
            val publicPictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            val targetDir = File(publicPictures, "AmePlayer")
            val effectiveDir = if (targetDir.exists() || targetDir.mkdirs()) {
                targetDir
            } else {
                File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir, "AmePlayer").apply {
                    mkdirs()
                }
            }
            val outFile = uniqueFile(effectiveDir, fileName)
            outFile.writeBytes(bytes)
            runCatching {
                MediaScannerConnection.scanFile(context, arrayOf(outFile.absolutePath), arrayOf(mimeType), null)
            }
            return effectiveDir.absolutePath
        }
    }

    private fun uniqueFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "${stem}_$counter$ext")
            counter++
        }
        return candidate
    }
}
