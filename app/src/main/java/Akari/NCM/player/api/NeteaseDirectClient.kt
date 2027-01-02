package Akari.NCM.player.api

import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.data.UserSessionManager
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Direct HTTP transport client for NetEase Cloud Music official endpoints.
 * Handles WeAPI, EAPI, and XEAPI signature encryption, cookie injection, and response decryption.
 */
@Singleton
class NeteaseDirectClient @Inject constructor(
    private val sessionManager: UserSessionManager? = null
) {
    private val xeapiKeyStore: XeapiKeyStore by lazy {
        NeteaseXeapiKeyStore(context = sessionManager?.appContext)
    }

    companion object {
        private const val TAG = "NeteaseDirectClient"
        private const val UA_PC =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        private const val UA_EAPI =
            "Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/91.0.4472.164 Safari/537.36"
        private const val BASE_COOKIE =
            "os=pc; osver=Microsoft-Windows-10-Professional-build-10512-64bit; appver=3.0.1.201552"
        const val ANDROID_VIVID_COOKIE =
            "os=android; appver=9.5.61"
        private const val XEAPI_APP_VERSION = "9.5.61"

        private val CHINA_IPS = listOf(
            "116.25.146.177",
            "183.14.132.221",
            "220.181.38.148",
            "120.232.145.185",
            "117.136.8.12"
        )
    }

    private fun getFakeIp(): String = CHINA_IPS.random()

    private fun getCookieHeader(
        isolateSession: Boolean = false,
        cookieSuffix: String = BASE_COOKIE
    ): String {
        val stored = if (isolateSession) "" else (sessionManager?.getCookie() ?: "")
        val cleaned = UserSessionManager.cleanCookieString(stored)
        return if (cleaned.isNotBlank()) "$cleaned; $cookieSuffix" else cookieSuffix
    }

    private fun extractMusicU(cookie: String): String? =
        Regex("(?:^|;\\s*)MUSIC_U=([^;]+)").find(cookie)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

    /**
     * Post an EAPI encrypted request.
     * [apiPath] is the plaintext API path used for signature calculation (e.g. /api/v3/song/detail).
     * [url] is the target endpoint URL (e.g. https://interface.music.163.com/eapi/v3/song/detail).
     */
    suspend fun postEapi(
        client: HttpClient,
        url: String,
        apiPath: String,
        jsonPayload: String,
        cookieSuffix: String = BASE_COOKIE
    ): String {
        val encrypted = NeteaseCrypto.eapi(apiPath, jsonPayload)
        val bodyContent = "params=" + URLEncoder.encode(encrypted, "UTF-8")
        val ip = getFakeIp()

        val response: HttpResponse = client.post(url) {
            header("User-Agent", UA_EAPI)
            header("Cookie", getCookieHeader(isolateSession = false, cookieSuffix = cookieSuffix))
            header("X-Real-IP", ip)
            header("X-Forwarded-For", ip)
            contentType(ContentType.Application.FormUrlEncoded)
            setBody(bodyContent)
        }

        val rawBody = response.bodyAsText().trim()
        return if (rawBody.length >= 32 && rawBody.matches(Regex("^[0-9a-fA-F]+$"))) {
            NeteaseCrypto.decryptEapiResponse(rawBody) ?: rawBody
        } else {
            rawBody
        }
    }

    /**
     * Post a WeAPI encrypted request.
     * Returns Pair of (response body text, list of Set-Cookie header values).
     */
    suspend fun postWeapi(
        client: HttpClient,
        url: String,
        jsonPayload: String,
        isQrLogin: Boolean = false
    ): Pair<String, List<String>> {
        val form = NeteaseCrypto.weapi(jsonPayload)
        val bodyContent = "params=" + URLEncoder.encode(form.params, "UTF-8") +
                "&encSecKey=" + URLEncoder.encode(form.encSecKey, "UTF-8")
        val ip = getFakeIp()

        val response: HttpResponse = client.post(url) {
            header("User-Agent", UA_PC)
            header("Referer", NeteaseEndpoints.HOST_DEFAULT)
            header("Cookie", getCookieHeader(isolateSession = isQrLogin))
            header("X-Real-IP", ip)
            header("X-Forwarded-For", ip)
            contentType(ContentType.Application.FormUrlEncoded)
            setBody(bodyContent)
        }

        val body = response.bodyAsText()
        val setCookies = response.headers.getAll("Set-Cookie") ?: emptyList()
        return Pair(body, setCookies)
    }

    /**
     * Post an XEAPI encrypted request (B/S/R form body to interface3.music.163.com).
     * Used for authenticated write operations such as posting, replying, and deleting comments.
     */
    internal suspend fun postXeapi(
        client: HttpClient,
        url: String,
        formParams: Map<String, String>,
        keyStoreOverride: XeapiKeyStore? = null
    ): String {
        val store = keyStoreOverride ?: xeapiKeyStore
        val initialKey = store.getOrFetchPublicKey()
            ?: throw IOException("无法获取网易云设备安全密钥，请检查网络后重试")
        val firstBody = executeXeapiOnce(client, url, formParams, initialKey)

        // If server indicates key/auth encryption error, refresh device key once and retry
        val parsedCode = runCatching {
            (Json.parseToJsonElement(firstBody) as? JsonObject)?.get("code")?.jsonPrimitive?.intOrNull
        }.getOrNull()
        if (parsedCode == null || parsedCode == -460 || parsedCode == 403 || parsedCode == 400) {
            val refreshedKey = runCatching { store.refresh() }.getOrNull()
            if (refreshedKey != null && refreshedKey.version != initialKey.version) {
                return executeXeapiOnce(client, url, formParams, refreshedKey)
            }
        }
        return firstBody
    }

    private suspend fun executeXeapiOnce(
        client: HttpClient,
        url: String,
        formParams: Map<String, String>,
        keyState: XeapiPublicKeyState
    ): String {
        val encrypted = NeteaseXeapiCrypto.assembleRequest(
            data = formParams,
            publicKeyState = keyState,
            os = "android"
        )
        val bodyContent = "B=" + URLEncoder.encode(encrypted.b, "UTF-8") +
            "&S=" + URLEncoder.encode(encrypted.s, "UTF-8") +
            "&R=" + URLEncoder.encode(encrypted.r, "UTF-8")

        val ip = getFakeIp()
        val deviceId = NeteaseDeviceIdentity.currentDeviceId()
        val osVer = NeteaseDeviceIdentity.currentOsRelease()
        val model = NeteaseDeviceIdentity.currentModel()
        val buildVer = (System.currentTimeMillis() / 1000L).toString()
        val sessionCookies = UserSessionManager.cleanCookieString(sessionManager?.getCookie().orEmpty())
        val musicU = extractMusicU(sessionCookies)

        val cookieParts = mutableListOf(
            "os=android",
            "osver=$osVer",
            "appver=$XEAPI_APP_VERSION",
            "deviceId=$deviceId",
            "sDeviceId=$deviceId",
            "buildver=$buildVer"
        )
        if (sessionCookies.isNotBlank()) {
            cookieParts.add(sessionCookies)
        }

        val response: HttpResponse = client.post(url) {
            header(
                "User-Agent",
                "NeteaseMusic/$XEAPI_APP_VERSION.260802021928(9005061);Dalvik/2.1.0 (Linux; U; Android $osVer; $model)"
            )
            header("X-Client-Enc-State", "ENCRYPTED")
            header("x-aeapi", "true")
            header("x-deviceid", deviceId)
            header("x-os", "android")
            header("x-osver", osVer)
            header("x-appver", XEAPI_APP_VERSION)
            header("x-sdeviceid", deviceId)
            header("x-buildver", buildVer)
            if (!musicU.isNullOrBlank()) {
                header("x-music-u", musicU)
            }
            header("Cookie", cookieParts.joinToString("; "))
            header("X-Real-IP", ip)
            header("X-Forwarded-For", ip)
            contentType(ContentType.Application.FormUrlEncoded)
            setBody(bodyContent)
        }

        val rawBytes = response.bodyAsBytes()
        if (rawBytes.isEmpty()) return ""
        val asUtf8 = runCatching { String(rawBytes, Charsets.UTF_8).trim() }.getOrDefault("")
        if (asUtf8.startsWith("{") && asUtf8.endsWith("}")) {
            return asUtf8
        }
        return runCatching {
            NeteaseXeapiCrypto.decryptResponseBody(rawBytes)
        }.getOrElse { e ->
            AppLogger.w(TAG, "XEAPI response decrypt failed: ${e.message}")
            asUtf8
        }
    }
}