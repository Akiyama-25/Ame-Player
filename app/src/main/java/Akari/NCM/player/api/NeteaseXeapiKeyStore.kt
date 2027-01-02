package Akari.NCM.player.api

import Akari.NCM.player.core.AppLogger
import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal object NeteaseDeviceIdentity {
    fun computeDeviceId(brand: String, model: String, board: String): String {
        return try {
            val raw = "${brand}_${model}_${board}"
            MessageDigest.getInstance("MD5")
                .digest(raw.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        } catch (_: Exception) {
            model.ifBlank { "android_device" }
        }
    }

    fun currentDeviceId(): String = computeDeviceId(
        brand = Build.BRAND.orEmpty().ifBlank { "Android" },
        model = Build.MODEL.orEmpty().ifBlank { "Generic" },
        board = Build.BOARD.orEmpty().ifBlank { "board" }
    )

    fun currentOsRelease(): String = Build.VERSION.RELEASE.orEmpty().ifBlank { "14" }

    fun currentModel(): String = Build.MODEL.orEmpty().ifBlank { "Android" }
}

internal interface XeapiKeyStore {
    suspend fun getOrFetchPublicKey(): XeapiPublicKeyState?
    suspend fun refresh(): XeapiPublicKeyState?
}

/**
 * Fetches and caches NetEase XEAPI device registration public key & sk using an isolated OkHttpClient
 * (no session cookie leakage).
 */
internal class NeteaseXeapiKeyStore(
    context: Context? = null,
    private val deviceIdProvider: () -> String = { NeteaseDeviceIdentity.currentDeviceId() }
) : XeapiKeyStore {

    companion object {
        private const val TAG = "NeteaseXeapiKeyStore"
        private const val PREF_NAME = "ame_xeapi_keystore"
        private const val KEY_VERSION = "version"
        private const val KEY_PUBLIC_KEY = "public_key"
        private const val KEY_SK = "sk"
        private const val KEY_FETCH_UA =
            "NeteaseMusic/9.5.61.260802021928(9005061);Dalvik/2.1.0 (Linux; U; Android 12; HBN-AL00 Build/cd737a2.0)"
    }

    private val prefs = context?.applicationContext?.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val mutex = Mutex()
    @Volatile
    private var memoryCache: XeapiPublicKeyState? = null
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val rawClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    override suspend fun getOrFetchPublicKey(): XeapiPublicKeyState? {
        readCached()?.let { return it }
        return mutex.withLock {
            readCached()?.let { return@withLock it }
            registerAndCache(clearPrevious = false)
        }
    }

    override suspend fun refresh(): XeapiPublicKeyState? = mutex.withLock {
        registerAndCache(clearPrevious = true)
    }

    private fun readCached(): XeapiPublicKeyState? {
        memoryCache?.let { return it }
        val p = prefs ?: return null
        val publicKey = p.getString(KEY_PUBLIC_KEY, null)?.takeIf { it.isNotBlank() } ?: return null
        val sk = p.getString(KEY_SK, null)?.takeIf { it.isNotBlank() } ?: return null
        val state = XeapiPublicKeyState(
            version = p.getString(KEY_VERSION, "").orEmpty(),
            publicKey = publicKey,
            sk = sk
        )
        memoryCache = state
        return state
    }

    private fun saveCached(state: XeapiPublicKeyState) {
        memoryCache = state
        prefs?.edit()
            ?.putString(KEY_VERSION, state.version)
            ?.putString(KEY_PUBLIC_KEY, state.publicKey)
            ?.putString(KEY_SK, state.sk.orEmpty())
            ?.apply()
    }

    private fun clearCached() {
        memoryCache = null
        prefs?.edit()?.clear()?.apply()
    }

    private suspend fun registerAndCache(clearPrevious: Boolean): XeapiPublicKeyState? = withContext(Dispatchers.IO) {
        val previous = if (clearPrevious) {
            clearCached()
            null
        } else {
            readCached()
        }

        val deviceId = deviceIdProvider()
        val fetched = try {
            fetchPublicKey(deviceId, currentKeyVersion = previous?.version.orEmpty())
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.w(TAG, "XEAPI device key fetch failed: ${e.message}")
            return@withContext null
        }

        val merged = fetched.copy(
            publicKey = fetched.publicKey.ifEmpty { previous?.publicKey.orEmpty() },
            sk = fetched.sk?.takeIf { it.isNotEmpty() } ?: previous?.sk
        )
        if (merged.publicKey.isEmpty() || merged.sk.isNullOrEmpty()) {
            AppLogger.w(TAG, "XEAPI device key response missing required key fields")
            return@withContext null
        }
        saveCached(merged)
        merged
    }

    private fun fetchPublicKey(deviceId: String, currentKeyVersion: String): XeapiPublicKeyState {
        val nonce = buildString(16) {
            repeat(16) { append(('0'..'9').random()) }
        }
        val timestamp = System.currentTimeMillis().toString()
        val signature = NeteaseXeapiCrypto.signKeyRequest(timestamp, nonce)

        val formBody = FormBody.Builder()
            .add("appVersion", "9.5.61")
            .add("currentKeyVersion", currentKeyVersion)
            .add("deviceId", deviceId)
            .add("nonce", nonce)
            .add("os", "android")
            .add("requestType", "active")
            .add("signature", signature)
            .add("t1", "")
            .add("t2", "")
            .add("timestamp", timestamp)
            .add("uid", "")
            .build()

        val requestBuilder = Request.Builder()
            .url(NeteaseEndpoints.URL_XEAPI_SECURITY_KEY_GET)
            .header("User-Agent", KEY_FETCH_UA)
            .post(formBody)
        if (deviceId.isNotEmpty()) {
            requestBuilder.header("Cookie", "deviceId=$deviceId")
        }

        rawClient.newCall(requestBuilder.build()).execute().use { response ->
            val bodyString = response.body?.string().orEmpty()
            if (!response.isSuccessful || bodyString.isBlank()) {
                throw IllegalStateException("XEAPI key fetch HTTP ${response.code}")
            }
            val root = json.parseToJsonElement(bodyString) as? JsonObject
                ?: throw IllegalStateException("XEAPI key fetch invalid JSON")
            val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
            if (code != 200) {
                throw IllegalStateException("XEAPI key fetch code=$code")
            }
            val data = root["data"] as? JsonObject
                ?: throw IllegalStateException("XEAPI key fetch missing data")
            val encryptedData = data["encryptedData"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (encryptedData.isBlank()) {
                throw IllegalStateException("XEAPI key fetch missing encryptedData")
            }
            val respSignature = data["signature"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val respTimestamp = data["timestamp"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (respSignature.isNotEmpty() && respTimestamp.isNotEmpty()) {
                val expected = NeteaseXeapiCrypto.signKeyRequest(respTimestamp, nonce)
                if (expected != respSignature) {
                    throw IllegalStateException("XEAPI key fetch signature mismatch")
                }
            }
            return NeteaseXeapiCrypto.decryptPublicKeyResponse(encryptedData)
        }
    }
}
