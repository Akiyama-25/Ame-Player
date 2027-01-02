package Akari.NCM.player.api

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class NeteaseXeapiCryptoTest {

    private fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i ->
            ((Character.digit(hex[i * 2], 16) shl 4) + Character.digit(hex[i * 2 + 1], 16)).toByte()
        }

    private fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    @Test
    fun x25519MatchesRfc7748Section61TestVectors() {
        val alicePriv = hexToBytes("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val aliceExpectedPub = "8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a"
        val bobPriv = hexToBytes("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        val bobExpectedPub = "de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f"
        val expectedShared = "4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742"

        val alicePub = X25519.publicFromPrivate(alicePriv)
        val bobPub = X25519.publicFromPrivate(bobPriv)
        assertEquals(aliceExpectedPub, bytesToHex(alicePub))
        assertEquals(bobExpectedPub, bytesToHex(bobPub))

        val sharedAlice = X25519.scalarMult(alicePriv, bobPub)
        val sharedBob = X25519.scalarMult(bobPriv, alicePub)
        assertEquals(expectedShared, bytesToHex(sharedAlice))
        assertArrayEquals(sharedAlice, sharedBob)
    }

    @Test
    fun decryptPublicKeyResponseAndAssembleRequestRoundtrip() {
        val peerPriv = hexToBytes("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        val peerPubBase64 = Base64.getEncoder().encodeToString(X25519.publicFromPrivate(peerPriv))
        val rawKeyJson = """{"version":"v123","publicKey":"$peerPubBase64","sk":"device-secret-key"}"""
        val encryptedKeyResp = Base64.getEncoder().encodeToString(
            NeteaseXeapiCrypto.aesEcbEncrypt(NeteaseXeapiCrypto.XEAPI_STATIC_KEY, rawKeyJson.toByteArray())
        )

        val keyState = NeteaseXeapiCrypto.decryptPublicKeyResponse(encryptedKeyResp)
        assertEquals("v123", keyState.version)
        assertEquals(peerPubBase64, keyState.publicKey)
        assertEquals("device-secret-key", keyState.sk)

        val dynamicKey = ByteArray(16) { (it + 1).toByte() }
        val mask = ByteArray(16) { (it + 16).toByte() }
        val ephemeralPriv = hexToBytes("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val iv = ByteArray(12) { (it + 3).toByte() }

        val form = NeteaseXeapiCrypto.assembleRequest(
            data = linkedMapOf("threadId" to "R_SO_4_186016", "content" to "hello"),
            publicKeyState = keyState,
            os = "android",
            dynamicKey = dynamicKey,
            midTransformMask = mask,
            ephemeralPrivateKey = ephemeralPriv,
            gcmIv = iv
        )

        // Verify R decrypts to "v123|"
        val rPlain = String(
            NeteaseXeapiCrypto.aesEcbDecrypt(NeteaseXeapiCrypto.XEAPI_STATIC_KEY, Base64.getDecoder().decode(form.r))
        )
        assertEquals("v123|", rPlain)

        // Verify S decrypts on peer side via X25519 + HKDF + AES-GCM
        val sBytes = Base64.getDecoder().decode(form.s)
        val ephPubFromS = sBytes.copyOfRange(0, 32)
        val ivFromS = sBytes.copyOfRange(32, 44)
        val gcmCipher = sBytes.copyOfRange(44, sBytes.size)
        val peerShared = X25519.scalarMult(peerPriv, ephPubFromS)
        val peerAesKey = NeteaseXeapiCrypto.deriveAesKey(peerShared, ephPubFromS)
        val gcmDec = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(peerAesKey, "AES"), GCMParameterSpec(128, ivFromS))
        }.doFinal(gcmCipher)
        val expectedDynamicB64 = Base64.getEncoder().encodeToString(dynamicKey)
        assertEquals("$expectedDynamicB64|android|device-secret-key", String(gcmDec, Charsets.UTF_8))

        // Verify B is non-empty valid Base64
        assertTrue(Base64.getDecoder().decode(form.b).isNotEmpty())
    }

    @Test
    fun decryptResponseBodyHandlesPlainAndGzipPayloads() {
        val sampleJson = """{"code":200,"comment":{"commentId":9988,"content":"nice"}}"""
        val eapiKey = "e82ckenh8dichen8".toByteArray(Charsets.UTF_8)

        val plainEncrypted = NeteaseXeapiCrypto.aesEcbEncrypt(eapiKey, sampleJson.toByteArray(Charsets.UTF_8))
        assertEquals(sampleJson, NeteaseXeapiCrypto.decryptResponseBody(plainEncrypted))

        val gzOut = ByteArrayOutputStream()
        GZIPOutputStream(gzOut).use { it.write(sampleJson.toByteArray(Charsets.UTF_8)) }
        val gzipEncrypted = NeteaseXeapiCrypto.aesEcbEncrypt(eapiKey, gzOut.toByteArray())
        assertEquals(sampleJson, NeteaseXeapiCrypto.decryptResponseBody(gzipEncrypted))
    }

    @Test
    fun signKeyRequestProducesConsistentNonBlankBase64Signature() {
        val sig1 = NeteaseXeapiCrypto.signKeyRequest("1735800000000", "1234567890123456")
        val sig2 = NeteaseXeapiCrypto.signKeyRequest("1735800000000", "1234567890123456")
        assertEquals(sig1, sig2)
        assertEquals(32, Base64.getDecoder().decode(sig1).size)
    }
}
