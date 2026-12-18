package Akari.NCM.player.api

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class NeteaseClientLogCipherTest {

    @Test
    fun `chacha20 matches RFC 8439 section 2_4_2 test vector`() {
        val key = ByteArray(32) { it.toByte() }
        val nonce = byteArrayOf(
            0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x4a,
            0x00, 0x00, 0x00, 0x00
        )
        val plaintext = ("Ladies and Gentlemen of the class of '99: " +
            "If I could offer you only one tip for the future, sunscreen would be it.")
            .toByteArray(StandardCharsets.US_ASCII)

        val ciphertext = NeteaseClientLogCipher.chacha20(key, 1, nonce, plaintext)
        val expectedHex =
            "6e2e359a2568f98041ba0728dd0d6981" +
                "e97e7aec1d4360c20a27afccfd9fae0b" +
                "f91b65c5524733ab8f593dabcd62b357" +
                "1639d624e65152ab8f530c359f0861d8" +
                "07ca0dbf500d6a6156a38e088a22b65e" +
                "52bc514d16ccf806818ce91ab7793736" +
                "5af90bbf74a35be6b40b8eedf2785e42" +
                "874d"
        assertEquals(expectedHex, ciphertext.toHex())
        assertArrayEquals(plaintext, NeteaseClientLogCipher.chacha20(key, 1, nonce, ciphertext))
    }

    @Test
    fun `zstdRawFrame writes valid magic header and raw block`() {
        val input = "hello ncbl".toByteArray(StandardCharsets.UTF_8)
        val frame = NeteaseClientLogCipher.zstdRawFrame(input)

        // Magic 0xFD2FB528 little-endian: 28 B5 2F FD
        assertEquals("28b52ffd", frame.copyOfRange(0, 4).toHex())
        // Single_Segment + 4-byte FCS
        assertEquals(0xA0, frame[4].toInt() and 0xff)
        // 4-byte content size = 10
        assertEquals(input.size, frame[5].toInt() and 0xff)
        // Raw block payload starts at offset 12 (4 magic + 1 fhd + 4 fcs + 3 block header)
        assertArrayEquals(input, frame.copyOfRange(12, frame.size))
    }

    @Test
    fun `encode builds valid NCBL v3 header and decryptable metadata and body`() {
        val key = ByteArray(32) { (it + 1).toByte() }
        val uuid = ByteArray(16) { (0x10 + it).toByte() }
        val entropy = NeteaseClientLogEntropy(key = key, uuid = uuid, baseSequence = 42)
        val meta = """{"os":"pc","mode":"Xiaomi 14"}""".toByteArray(StandardCharsets.UTF_8)
        val body = "1700000000\u0001_plv\u0001{\"id\":\"123\"}".toByteArray(StandardCharsets.UTF_8)

        val encoded = NeteaseClientLogCipher.encode(meta, body, entropy)
        assertEquals("NCBL", String(encoded.copyOfRange(0, 4), StandardCharsets.US_ASCII))
        assertEquals(3, readIntLe(encoded, 4))
        val headerSize = readShortLe(encoded, 8)
        assertEquals(70 + 4 + meta.size, headerSize)
        assertArrayEquals(uuid, encoded.copyOfRange(10, 26))
        val wrappedKey = encoded.copyOfRange(26, 58)
        assertEquals(42, readIntLe(encoded, 58))
        assertEquals(42, readIntLe(encoded, 62))
        assertEquals(0x4343, readShortLe(encoded, 70))
        val metaLen = readShortLe(encoded, 72)
        assertEquals(meta.size, metaLen)

        val nonce = uuid.copyOfRange(0, 12)
        val counter = readIntLe(uuid, 12) ushr 2
        val decryptedMeta = NeteaseClientLogCipher.chacha20(
            wrappedKey,
            counter,
            nonce,
            encoded.copyOfRange(74, 74 + metaLen)
        )
        assertArrayEquals(meta, decryptedMeta)

        val frameLen = readShortLe(encoded, headerSize)
        val frameSeq = readIntLe(encoded, headerSize + 2)
        assertEquals(42, frameSeq)
        val decryptedFrame = NeteaseClientLogCipher.chacha20(
            key,
            counter,
            nonce,
            encoded.copyOfRange(headerSize + 6, headerSize + 6 + frameLen)
        )
        assertTrue(decryptedFrame.size > body.size)
        assertArrayEquals(NeteaseClientLogCipher.zstdRawFrame(body), decryptedFrame)
    }

    private fun readShortLe(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)

    private fun readIntLe(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
