package Akari.NCM.player.api

import Akari.NCM.player.core.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

private const val SCROBBLE_LOG_TAG = "AME_NETEASE_SCROBBLE"

/**
 * Uploads a NetEase listening session: registers the device name once per deviceId, then uploads
 * _plv (play view) and _pld (play duration) NCBL v3 encrypted logs sequentially.
 *
 * The underlying OkHttp client intentionally uses CookieJar.NO_COOKIES so the HTTP Cookie header
 * matches the NCBL encrypted metadata profile verbatim.
 *
 * Adapted from cwuom/NeriPlayer (#865).
 */
internal class NeteaseScrobbleUploader(
    private val naming: NeteaseScrobbleDeviceNaming = NeteaseScrobbleDeviceNaming(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
    private val entropy: () -> NeteaseClientLogEntropy = { NeteaseClientLogEntropy.random(random) },
    private val httpClient: OkHttpClient = defaultClient()
) {
    @Throws(IOException::class)
    suspend fun upload(
        identity: NeteaseScrobbleIdentity,
        scrobble: NeteaseScrobble,
        execute: suspend (Request) -> String = ::executeHttpRequest
    ) {
        nameDeviceIfNeeded(identity, execute)
        val nowMs = clock()
        val profile = buildNeteaseClientLogProfile(identity, nowMs)
        val recordSec = scrobble.recordedAtSec.takeIf { it > 0L } ?: (nowMs / 1000L)
        buildNeteaseScrobbleRecords(scrobble, recordSec).forEach { record ->
            uploadRecord(profile, record, execute)
        }
    }

    private suspend fun uploadRecord(
        profile: Map<String, String>,
        record: String,
        execute: suspend (Request) -> String
    ) {
        val fileName = neteaseClientLogFileName(random.nextInt(), random.nextLong())
        val payload = NeteaseClientLogCipher.encode(
            meta = neteaseClientLogMeta(profile),
            body = record.toByteArray(StandardCharsets.UTF_8),
            entropy = entropy()
        )
        val raw = try {
            execute(buildUploadRequest(NETEASE_CLIENT_LOG_UPLOAD_URL, profile, fileName, payload))
        } catch (error: IOException) {
            AppLogger.w(
                SCROBBLE_LOG_TAG,
                "Primary clientlog3 upload failed (${error.javaClass.simpleName}), trying music.163.com fallback"
            )
            execute(buildUploadRequest(NETEASE_CLIENT_LOG_FALLBACK_UPLOAD_URL, profile, fileName, payload))
        }
        if (!neteaseClientLogAccepted(raw, fileName)) {
            val code = parseNeteaseResponseCode(raw)
            throw IOException("NetEase client log not accepted: code=$code")
        }
    }

    private fun buildUploadRequest(
        url: String,
        profile: Map<String, String>,
        fileName: String,
        payload: ByteArray
    ): Request {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, payload.toRequestBody("multipart/form-data".toMediaType()))
            .build()
        return Request.Builder()
            .url(url)
            .header("User-Agent", NETEASE_CLIENT_LOG_USER_AGENT)
            .header("Referer", NETEASE_CLIENT_LOG_REFERER)
            .header("Cookie", neteaseClientLogCookieHeader(profile))
            .post(body)
            .build()
    }

    private suspend fun nameDeviceIfNeeded(
        identity: NeteaseScrobbleIdentity,
        execute: suspend (Request) -> String
    ) {
        val startedAtMs = clock()
        if (!naming.shouldName(identity.deviceId, startedAtMs)) return
        val named = try {
            requestDeviceName(identity, startedAtMs, execute)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            AppLogger.w(SCROBBLE_LOG_TAG, "Device naming failed: ${error.javaClass.simpleName}")
            false
        }
        naming.record(identity.deviceId, named, clock())
    }

    private suspend fun requestDeviceName(
        identity: NeteaseScrobbleIdentity,
        nowMs: Long,
        execute: suspend (Request) -> String
    ): Boolean {
        val header = buildNeteaseDeviceNameHeader(identity, nowMs, random.nextInt(10_000))
        val payloadJson = buildNeteaseDeviceNamePayloadJson(identity, header)
        val encryptedParams = NeteaseCrypto.eapi(NETEASE_DEVICE_NAME_API_PATH, payloadJson)
        val form = FormBody.Builder(StandardCharsets.UTF_8)
            .add("params", encryptedParams)
            .build()
        val request = Request.Builder()
            .url(NETEASE_DEVICE_NAME_URL)
            .header("User-Agent", NETEASE_CLIENT_LOG_USER_AGENT)
            .header("Cookie", neteaseEapiCookieHeader(header))
            .post(form)
            .build()
        val raw = execute(request)
        val code = parseNeteaseResponseCode(raw)
        if (code != 200) {
            AppLogger.w(SCROBBLE_LOG_TAG, "Device naming rejected: code=$code")
        }
        return code == 200
    }

    private suspend fun executeHttpRequest(request: Request): String = withContext(Dispatchers.IO) {
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} for ${request.url.encodedPath}")
            }
            response.body?.string().orEmpty()
        }
    }

    companion object {
        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
