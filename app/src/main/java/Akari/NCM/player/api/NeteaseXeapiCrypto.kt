package Akari.NCM.player.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cached XEAPI device key state obtained from NetEase anti-crawler key endpoint.
 */
data class XeapiPublicKeyState(
    val version: String,
    val publicKey: String,
    val sk: String?
)

data class XeapiEncryptedForm(
    val b: String,
    val s: String,
    val r: String
)

/**
 * NetEase Cloud Music XEAPI cryptographic implementation (X25519 + HKDF-SHA256 + AES-GCM/ECB + HMAC).
 * Protocol reference: MIT-licensed rinchao0721/Melodia.
 */
internal object NeteaseXeapiCrypto {
    internal val XEAPI_STATIC_KEY: ByteArray = hexToBytes(
        "ab1d5a430f6bb04a3f01e81ddd72bd916d5ce591248ac128714806d7f8fb1b84"
    )

    private const val XEAPI_SIGN_KEY =
        "mUHCwVNWJbunMqAHf5MImuirT6plvs6VSFW62MGHstFQxhBGdEoIhLItH3djc4+FB/OKty3+lL2rGeoFBpVe5g=="

    private const val EAPI_KEY = "e82ckenh8dichen8"

    private val secureRandom = SecureRandom()
    private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

    fun signKeyRequest(timestamp: String, nonce: String): String {
        val digest = hmacSha256(
            XEAPI_SIGN_KEY.toByteArray(Charsets.UTF_8),
            (timestamp + nonce).toByteArray(Charsets.UTF_8)
        )
        return Base64.getEncoder().encodeToString(digest)
    }

    fun deriveAesKey(sharedSecret: ByteArray, ephemeralPublicRaw: ByteArray): ByteArray {
        val prk = hmacSha256(
            ByteArray(32),
            if (sharedSecret.isEmpty()) ByteArray(32) else sharedSecret
        )
        val okm = hmacSha256(prk, ephemeralPublicRaw + byteArrayOf(1))
        return okm.copyOfRange(0, 16)
    }

    fun gcmEncrypt(key: ByteArray, iv: ByteArray, plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return cipher.doFinal(plaintext)
    }

    fun aesEcbEncrypt(key: ByteArray, plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.doFinal(plaintext)
    }

    fun aesEcbDecrypt(key: ByteArray, ciphertext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.doFinal(ciphertext)
    }

    fun decryptPublicKeyResponse(encryptedDataBase64: String): XeapiPublicKeyState {
        val plaintext = aesEcbDecrypt(XEAPI_STATIC_KEY, Base64.getDecoder().decode(encryptedDataBase64))
        val obj = lenientJson.parseToJsonElement(String(plaintext, Charsets.UTF_8)) as? JsonObject
            ?: throw IllegalStateException("Invalid XEAPI key JSON")
        return XeapiPublicKeyState(
            version = obj["version"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            publicKey = obj["publicKey"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            sk = obj["sk"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
        )
    }

    fun decryptResponseBody(body: ByteArray): String {
        val decrypted = aesEcbDecrypt(EAPI_KEY.toByteArray(Charsets.UTF_8), body)
        val isGzip = decrypted.size >= 2 &&
            decrypted[0] == 0x1f.toByte() &&
            decrypted[1] == 0x8b.toByte()
        val plaintext = if (isGzip) {
            GZIPInputStream(ByteArrayInputStream(decrypted)).use { it.readBytes() }
        } else {
            decrypted
        }
        return String(plaintext, Charsets.UTF_8)
    }

    internal fun buildPlaintext(data: Map<String, String>): String {
        val encodedForm = data.entries.joinToString("&") { (key, value) ->
            "${URLEncoder.encode(key, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
        }
        val bodyBase64 = Base64.getEncoder().encodeToString(encodedForm.toByteArray(Charsets.UTF_8))
        return "{\"body\":\"$bodyBase64\",\"queryString\":\"e_r=true\"}"
    }

    internal fun midTransform(ciphertext: ByteArray, randomMask: ByteArray): ByteArray {
        val xored = ByteArray(ciphertext.size) { i ->
            (ciphertext[i].toInt() xor randomMask[i and 0x0f].toInt()).toByte()
        }
        val b64 = Base64.getEncoder().encodeToString(xored).toByteArray(Charsets.UTF_8)
        val rotate = if (b64.isNotEmpty()) (randomMask[0].toInt() and 0x0f) % b64.size else 0
        return randomMask + b64.copyOfRange(rotate, b64.size) + b64.copyOfRange(0, rotate)
    }

    fun assembleRequest(
        data: Map<String, String>,
        publicKeyState: XeapiPublicKeyState,
        os: String = "android",
        dynamicKey: ByteArray = randomBytes(16),
        midTransformMask: ByteArray = randomBytes(16),
        ephemeralPrivateKey: ByteArray = X25519.generatePrivateKey(secureRandom),
        gcmIv: ByteArray = randomBytes(12)
    ): XeapiEncryptedForm {
        val plaintext = buildPlaintext(data).toByteArray(Charsets.UTF_8)
        val innerCipher = aesEcbEncrypt(XEAPI_STATIC_KEY, plaintext)
        val transformed = midTransform(innerCipher, midTransformMask)
        val b = aesEcbEncrypt(dynamicKey, transformed)

        val ephemeralPubRaw = X25519.publicFromPrivate(ephemeralPrivateKey)
        val peerPubRaw = Base64.getDecoder().decode(publicKeyState.publicKey)
        val sharedSecret = X25519.scalarMult(ephemeralPrivateKey, peerPubRaw)
        val aesKey = deriveAesKey(sharedSecret, ephemeralPubRaw)
        val dynamicKeyBase64 = Base64.getEncoder().encodeToString(dynamicKey)
        val gcmPlaintext = "$dynamicKeyBase64|$os|${publicKeyState.sk ?: ""}".toByteArray(Charsets.UTF_8)
        val gcmOutput = gcmEncrypt(aesKey, gcmIv, gcmPlaintext)
        val s = ephemeralPubRaw + gcmIv + gcmOutput

        val r = aesEcbEncrypt(XEAPI_STATIC_KEY, "${publicKeyState.version}|".toByteArray(Charsets.UTF_8))

        return XeapiEncryptedForm(
            b = Base64.getEncoder().encodeToString(b),
            s = Base64.getEncoder().encodeToString(s),
            r = Base64.getEncoder().encodeToString(r)
        )
    }

    private fun hmacSha256(key: ByteArray, message: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(message)
    }

    private fun randomBytes(size: Int): ByteArray = ByteArray(size).also { secureRandom.nextBytes(it) }

    private fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i ->
            ((Character.digit(hex[i * 2], 16) shl 4) + Character.digit(hex[i * 2 + 1], 16)).toByte()
        }
}
