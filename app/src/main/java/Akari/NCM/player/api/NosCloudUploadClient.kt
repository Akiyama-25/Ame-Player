package Akari.NCM.player.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.Buffer
import okio.BufferedSink
import okio.source
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

internal interface NosCloudTransport {
    suspend fun fetchUploadHosts(bucket: String): List<String>

    suspend fun uploadStream(
        host: String,
        bucket: String,
        objectKey: String,
        token: String,
        md5: String,
        mimeType: String,
        contentLength: Long,
        openStream: () -> InputStream,
        onProgress: (Float) -> Unit
    )
}

/**
 * Isolated streaming HTTP client for NetEase NOS cloud audio uploads (wanproxy.127.net + NOS nodes).
 * Intentionally does NOT share [NcmApi.client] so session cookies (MUSIC_U) are never leaked to
 * storage hosts, and streams bytes in 16KB chunks to prevent OOM on large Hi-Res FLAC files.
 */
internal class NosCloudUploadClient(
    private val httpClient: OkHttpClient = defaultClient()
) : NosCloudTransport {

    companion object {
        private const val LBS_TIMEOUT_SEC = 15L
        private const val UPLOAD_TIMEOUT_SEC = 300L
        private const val STREAM_CHUNK_BYTES = 16 * 1024L

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(LBS_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(UPLOAD_TIMEOUT_SEC, TimeUnit.SECONDS)
            .writeTimeout(UPLOAD_TIMEOUT_SEC, TimeUnit.SECONDS)
            .build()
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun fetchUploadHosts(bucket: String): List<String> = withContext(Dispatchers.IO) {
        val url = "${NeteaseEndpoints.URL_NOS_LBS}?version=1.0&bucketname=$bucket"
        val request = Request.Builder().url(url).get().build()
        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful || body.isBlank()) return@use emptyList()
            runCatching {
                val root = json.parseToJsonElement(body) as? JsonObject ?: return@runCatching emptyList()
                val arr = root["upload"] as? JsonArray ?: return@runCatching emptyList()
                arr.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
            }.getOrDefault(emptyList())
        }
    }

    override suspend fun uploadStream(
        host: String,
        bucket: String,
        objectKey: String,
        token: String,
        md5: String,
        mimeType: String,
        contentLength: Long,
        openStream: () -> InputStream,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        val encodedKey = objectKey.replace("/", "%2F")
        val normalizedHost = host.trimEnd('/')
        val url = "$normalizedHost/$bucket/$encodedKey?offset=0&complete=true&version=1.0"

        val body = object : RequestBody() {
            override fun contentType() = mimeType.toMediaType()
            override fun contentLength() = contentLength

            override fun writeTo(sink: BufferedSink) {
                openStream().use { input ->
                    val source = input.source()
                    val buffer = Buffer()
                    var written = 0L
                    while (true) {
                        val read = source.read(buffer, STREAM_CHUNK_BYTES)
                        if (read == -1L) break
                        sink.write(buffer, read)
                        written += read
                        if (contentLength > 0L) {
                            onProgress((written.toFloat() / contentLength.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                }
            }
        }

        val request = Request.Builder()
            .url(url)
            .post(body)
            .header("x-nos-token", token)
            .apply {
                if (md5.isNotBlank()) {
                    header("Content-MD5", md5)
                }
            }
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("NOS 音频上传失败 (HTTP ${response.code})")
            }
        }
    }
}
