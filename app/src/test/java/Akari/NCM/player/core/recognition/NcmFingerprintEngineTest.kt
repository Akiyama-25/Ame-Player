package Akari.NCM.player.core.recognition

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.data.recognition.AudioTrimRangeHelper
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64
import kotlin.math.sin

class NcmFingerprintEngineTest {

    companion object {
        // Golden fingerprint produced by the official NetEase afp.wasm for:
        // 6s @ 48kHz mono PCM, pcm[i] = (sin(i * 0.01) * 0.5).toFloat()
        private const val GOLDEN_SINE_B64 =
            "uLsYcabnjbmgFsxqyv/mkSfnvs84rKhuzILZ1sIWCKHKUBINuqGfMpBzluCcEaP+" +
                "IfFLrF3CrcTr63VuTDJszpBWBgk/cw9OaraFMaWs9/8Q95ITS5FZ0TiE1mnW37LQ" +
                "lhF2I/xdvfVYHutPXWBEFPR9CXUyAixr3ormVQJLc/ZH8/e4CJnDOQh3pvDg73XD" +
                "iViMxPCxxzsZJf81pM8rkQ=="
    }

    @Test
    fun `fingerprintFixed6s matches official afp wasm golden plaintext bit-for-bit`() {
        val expectedCiphertext = Base64.getDecoder().decode(GOLDEN_SINE_B64)
        val expectedPlaintext = NcmFingerprintEngine.decryptFingerprintForTest(expectedCiphertext)

        val pcm = FloatArray(48000 * 6) { i ->
            (sin(i.toDouble() * 0.01) * 0.5).toFloat()
        }
        val fpBase64 = NcmFingerprintEngine.fingerprintFixed6s(pcm, 48000, 0.0)
        val actualCiphertext = Base64.getDecoder().decode(fpBase64)
        val actualPlaintext = NcmFingerprintEngine.decryptFingerprintForTest(actualCiphertext)

        assertArrayEquals(
            "Decrypted fingerprint plaintext must match official afp.wasm bit-for-bit",
            expectedPlaintext,
            actualPlaintext
        )
    }

    @Test
    fun `chooseAdaptiveLength satisfies NetEase server bucket and tolerance rules`() {
        // Direct bucket / within +/-1s tolerance -> KEEP
        val c3 = NcmFingerprintEngine.chooseAdaptiveLength(3.0)
        assertEquals(3, c3.formDurationSec)
        assertEquals(3.0, c3.usedSeconds, 1e-6)
        assertEquals(NcmFingerprintEngine.AdaptiveAction.KEEP, c3.action)

        val c5 = NcmFingerprintEngine.chooseAdaptiveLength(5.0)
        assertEquals(6, c5.formDurationSec) // Tie between 4 and 6 prefers larger bucket
        assertEquals(5.0, c5.usedSeconds, 1e-6)
        assertEquals(NcmFingerprintEngine.AdaptiveAction.KEEP, c5.action)

        val c15 = NcmFingerprintEngine.chooseAdaptiveLength(15.0)
        assertEquals(15, c15.formDurationSec)
        assertEquals(15.0, c15.usedSeconds, 1e-6)
        assertEquals(NcmFingerprintEngine.AdaptiveAction.KEEP, c15.action)

        // Gap 7..8s: tie at 7.5s prefers PAD to 8.0s (bucket 9)
        val c75 = NcmFingerprintEngine.chooseAdaptiveLength(7.5)
        assertEquals(9, c75.formDurationSec)
        assertEquals(8.0, c75.usedSeconds, 1e-6)
        assertEquals(NcmFingerprintEngine.AdaptiveAction.PAD, c75.action)

        // Gap 7..8s closer to 7.0s -> TRUNCATE to 7.0s (bucket 6)
        val c72 = NcmFingerprintEngine.chooseAdaptiveLength(7.2)
        assertEquals(6, c72.formDurationSec)
        assertEquals(7.0, c72.usedSeconds, 1e-6)
        assertEquals(NcmFingerprintEngine.AdaptiveAction.TRUNCATE, c72.action)

        // > 16s -> TRUNCATE to 16.0s (bucket 15)
        val c20 = NcmFingerprintEngine.chooseAdaptiveLength(20.0)
        assertEquals(15, c20.formDurationSec)
        assertEquals(16.0, c20.usedSeconds, 1e-6)
        assertEquals(NcmFingerprintEngine.AdaptiveAction.TRUNCATE, c20.action)

        // Too short (< 1s) -> throws
        try {
            NcmFingerprintEngine.chooseAdaptiveLength(0.5)
            fail("Expected IllegalArgumentException for < 1.0s audio")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `fingerprintAdaptive produces valid encrypted base64 across arbitrary trimmed lengths`() {
        val sampleRate = 44100
        val pcm = FloatArray(sampleRate * 12) { i ->
            (sin(2.0 * Math.PI * 440.0 * i / sampleRate) * 0.4 +
                sin(2.0 * Math.PI * 880.0 * i / sampleRate) * 0.25).toFloat()
        }
        val res = NcmFingerprintEngine.fingerprintAdaptive(
            pcm = pcm,
            sampleRate = sampleRate,
            offsetSec = 1.5,
            durationSec = 7.5
        )
        assertEquals(9, res.formDurationSec)
        assertEquals(8.0, res.usedSeconds, 0.01)
        assertTrue(res.rawData.isNotBlank())

        val plain = NcmFingerprintEngine.decryptFingerprintForTest(Base64.getDecoder().decode(res.rawData))
        assertTrue(String(plain, Charsets.US_ASCII).contains("hyai_1.2.0_client_1.0.0"))
        assertTrue(String(plain, Charsets.US_ASCII).contains("Peak"))
    }

    @Test
    fun `AudioTrimRangeHelper strictly enforces 15 second max window and bounds`() {
        // Short 8s file
        assertEquals(0L to 8_000L, AudioTrimRangeHelper.defaultRange(8_000L))
        // Long 3min file -> defaults to 0..10s
        assertEquals(0L to 10_000L, AudioTrimRangeHelper.defaultRange(180_000L))

        // Dragging end beyond start + 15s slides start right so length stays 15s
        val (s1, e1) = AudioTrimRangeHelper.adjustEnd(
            currentStartMs = 10_000L,
            newEndMs = 35_000L,
            totalDurationMs = 180_000L
        )
        assertEquals(20_000L, s1)
        assertEquals(35_000L, e1)
        assertTrue(e1 - s1 <= AudioTrimRangeHelper.MAX_DURATION_MS)

        // Dragging start left beyond end - 15s pulls end left so length stays 15s
        val (s2, e2) = AudioTrimRangeHelper.adjustStart(
            newStartMs = 5_000L,
            currentEndMs = 30_000L,
            totalDurationMs = 180_000L
        )
        assertEquals(5_000L, s2)
        assertEquals(20_000L, e2)
        assertTrue(e2 - s2 <= AudioTrimRangeHelper.MAX_DURATION_MS)

        // Shifting window clamps at 0 and totalDurationMs
        assertEquals(
            165_000L to 180_000L,
            AudioTrimRangeHelper.shiftWindow(160_000L, 175_000L, 20_000L, 180_000L)
        )
        assertEquals(
            0L to 15_000L,
            AudioTrimRangeHelper.shiftWindow(5_000L, 20_000L, -10_000L, 180_000L)
        )

        // Desired duration above 15s is clamped to 15s
        assertEquals(
            30_000L to 45_000L,
            AudioTrimRangeHelper.setWindowDuration(30_000L, 25_000L, 180_000L)
        )

        assertEquals("01:23.4", AudioTrimRangeHelper.formatTimestamp(83_450L, showTenths = true))
        assertEquals("01:23", AudioTrimRangeHelper.formatTimestamp(83_450L, showTenths = false))
    }

    @Test
    fun `NcmApi parseAudioMatchResponse extracts songs, covers and startTime`() {
        val sampleJson = """
            {
              "code": 200,
              "data": {
                "result": [
                  {
                    "startTime": 42500,
                    "score": 0.96,
                    "song": {
                      "id": 2097486090,
                      "name": "壱雫空",
                      "duration": 225000,
                      "artists": [
                        { "id": 54663532, "name": "MyGO!!!!!" }
                      ],
                      "album": {
                        "id": 177593152,
                        "name": "迷跡波",
                        "picUrl": "http://p1.music.126.net/example.jpg"
                      }
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val api = NcmApi(sessionManager = null)
        val parsed = api.parseAudioMatchResponse(sampleJson, httpStatus = 200)
        assertEquals(200, parsed.apiCode)
        assertEquals(1, parsed.matches.size)
        val match = parsed.matches.first()
        assertEquals("2097486090", match.song.id)
        assertEquals("壱雫空", match.song.title)
        assertEquals("MyGO!!!!!", match.song.artist)
        assertEquals("迷跡波", match.song.album)
        assertEquals("https://p1.music.126.net/example.jpg", match.song.coverUrl)
        assertEquals(42500L, match.startTimeMs)
        assertEquals(0.96, match.score ?: 0.0, 1e-6)
    }
}
