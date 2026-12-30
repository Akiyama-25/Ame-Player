package Akari.NCM.player.player

import Akari.NCM.player.core.eq.EqBand
import Akari.NCM.player.core.eq.EqResponseCalculator
import Akari.NCM.player.core.eq.FilterType
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class ParametricEqAudioProcessorTest {

    private fun createProcessor(sampleRate: Int, channels: Int, encoding: Int): ParametricEqAudioProcessor {
        val processor = ParametricEqAudioProcessor(useNativeIfAvailable = false)
        val outFormat = processor.configure(AudioFormat(sampleRate, channels, encoding))
        assertEquals(encoding, outFormat.encoding)
        assertEquals(sampleRate, outFormat.sampleRate)
        assertEquals(channels, outFormat.channelCount)
        processor.flush()
        return processor
    }

    private fun generateSineFloat(frames: Int, sampleRate: Int, freqHz: Double, amplitude: Double = 0.25): FloatArray {
        return FloatArray(frames) { n ->
            (amplitude * sin(2.0 * PI * freqHz * n / sampleRate)).toFloat()
        }
    }

    private fun encodePcm(samples: FloatArray, encoding: Int, channels: Int = 1): ByteBuffer {
        val frames = samples.size / channels
        val bytesPerSample = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> error("Unsupported encoding: $encoding")
        }
        val buf = ByteBuffer.allocate(frames * channels * bytesPerSample).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            when (encoding) {
                C.ENCODING_PCM_16BIT -> buf.putShort((s * 32768.0).roundToInt().coerceIn(-32768, 32767).toShort())
                C.ENCODING_PCM_24BIT -> {
                    val v = (s * 8388608.0).roundToInt().coerceIn(-8388608, 8388607)
                    buf.put((v and 0xFF).toByte())
                    buf.put(((v ushr 8) and 0xFF).toByte())
                    buf.put(((v ushr 16) and 0xFF).toByte())
                }
                C.ENCODING_PCM_32BIT -> buf.putInt((s * 2147483648.0).toLong().coerceIn(-2147483648L, 2147483647L).toInt())
                C.ENCODING_PCM_FLOAT -> buf.putFloat(s)
            }
        }
        buf.flip()
        return buf
    }

    private fun decodePcm(buf: ByteBuffer, encoding: Int): FloatArray {
        val dup = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val count = when (encoding) {
            C.ENCODING_PCM_16BIT -> dup.remaining() / 2
            C.ENCODING_PCM_24BIT -> dup.remaining() / 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> dup.remaining() / 4
            else -> error("Unsupported encoding: $encoding")
        }
        return FloatArray(count) {
            when (encoding) {
                C.ENCODING_PCM_16BIT -> dup.short.toFloat() / 32768f
                C.ENCODING_PCM_24BIT -> {
                    val b0 = dup.get().toInt() and 0xFF
                    val b1 = dup.get().toInt() and 0xFF
                    val b2 = dup.get().toInt()
                    ((b2 shl 16) or (b1 shl 8) or b0).toFloat() / 8388608f
                }
                C.ENCODING_PCM_32BIT -> dup.int.toFloat() / 2147483648f
                C.ENCODING_PCM_FLOAT -> dup.float
                else -> 0f
            }
        }
    }

    private fun measureRmsDb(samples: FloatArray, startFrame: Int, endFrame: Int): Double {
        var sumSq = 0.0
        val count = endFrame - startFrame
        for (i in startFrame until endFrame) {
            val s = samples[i].toDouble()
            sumSq += s * s
        }
        val rms = sqrt(sumSq / count.coerceAtLeast(1))
        return 20.0 * log10(rms.coerceAtLeast(1e-12))
    }

    @Test
    fun bypassPreservesExactBytesForAllEncodings() {
        val encodings = listOf(
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_24BIT,
            C.ENCODING_PCM_32BIT,
            C.ENCODING_PCM_FLOAT
        )
        for (encoding in encodings) {
            val processor = createProcessor(sampleRate = 48_000, channels = 2, encoding = encoding)
            processor.bypass()
            val inputSamples = generateSineFloat(frames = 512, sampleRate = 48_000, freqHz = 997.0)
            val inputBuf = encodePcm(inputSamples, encoding, channels = 2)
            val expectedBytes = ByteArray(inputBuf.remaining())
            inputBuf.duplicate().get(expectedBytes)

            processor.queueInput(inputBuf)
            val out = processor.output
            val actualBytes = ByteArray(out.remaining())
            out.get(actualBytes)

            assertArrayEquals("Bypass mismatch for encoding $encoding", expectedBytes, actualBytes)
        }
    }

    @Test
    fun peakLowShelfHighShelfMatchExpectedGain() {
        val sampleRate = 48_000
        val testCases = listOf(
            EqBand(FilterType.PEAK, fc = 1000.0, gainDb = 6.0, q = 1.41) to 1000.0,
            EqBand(FilterType.LOW_SHELF, fc = 200.0, gainDb = -5.0, q = 0.707) to 40.0,
            EqBand(FilterType.HIGH_SHELF, fc = 4000.0, gainDb = 4.5, q = 0.707) to 14000.0
        )

        for ((band, probeFreq) in testCases) {
            val processor = createProcessor(sampleRate = sampleRate, channels = 1, encoding = C.ENCODING_PCM_FLOAT)
            processor.apply(listOf(band), preampDb = 0.0)

            val input = generateSineFloat(frames = 16_384, sampleRate = sampleRate, freqHz = probeFreq, amplitude = 0.2)
            val inBuf = encodePcm(input, C.ENCODING_PCM_FLOAT)
            processor.queueInput(inBuf)
            val output = decodePcm(processor.output, C.ENCODING_PCM_FLOAT)

            val inDb = measureRmsDb(input, 8_192, 16_000)
            val outDb = measureRmsDb(output, 8_192, 16_000)
            val measuredGainDb = outDb - inDb
            val expectedGainDb = EqResponseCalculator.computeMagnitudeDb(listOf(band), probeFreq, sampleRate.toDouble())

            assertEquals(
                "Gain mismatch for ${band.type} at ${probeFreq}Hz",
                expectedGainDb,
                measuredGainDb,
                0.15
            )
        }
    }

    @Test
    fun allPcmEncodingsProcessWithExpectedGain() {
        val sampleRate = 48_000
        val band = EqBand(FilterType.PEAK, fc = 1000.0, gainDb = 3.5, q = 1.0)
        val expectedGainDb = EqResponseCalculator.computeMagnitudeDb(listOf(band), 1000.0, sampleRate.toDouble())

        for (encoding in listOf(
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_24BIT,
            C.ENCODING_PCM_32BIT,
            C.ENCODING_PCM_FLOAT
        )) {
            val processor = createProcessor(sampleRate = sampleRate, channels = 1, encoding = encoding)
            processor.apply(listOf(band), preampDb = 0.0)

            val input = generateSineFloat(frames = 12_288, sampleRate = sampleRate, freqHz = 1000.0, amplitude = 0.2)
            processor.queueInput(encodePcm(input, encoding))
            val output = decodePcm(processor.output, encoding)

            val inDb = measureRmsDb(input, 6_000, 12_000)
            val outDb = measureRmsDb(output, 6_000, 12_000)
            assertEquals("Encoding $encoding gain mismatch", expectedGainDb, outDb - inDb, 0.2)
        }
    }

    @Test
    fun inverseCascadeProducesFlatResponse() {
        val sampleRate = 48_000
        val band = EqBand(FilterType.PEAK, fc = 2500.0, gainDb = 7.0, q = 2.0)
        val processor = createProcessor(sampleRate = sampleRate, channels = 1, encoding = C.ENCODING_PCM_FLOAT)
        processor.apply(listOf(band, band.inverted()), preampDb = 0.0)

        val input = generateSineFloat(frames = 12_288, sampleRate = sampleRate, freqHz = 2500.0, amplitude = 0.25)
        processor.queueInput(encodePcm(input, C.ENCODING_PCM_FLOAT))
        val output = decodePcm(processor.output, C.ENCODING_PCM_FLOAT)

        val inDb = measureRmsDb(input, 6_000, 12_000)
        val outDb = measureRmsDb(output, 6_000, 12_000)
        assertEquals(0.0, outDb - inDb, 0.05)
    }

    @Test
    fun sampleRateChangeAndFlushResetFilterState() {
        val band = EqBand(FilterType.PEAK, fc = 1000.0, gainDb = 6.0, q = 1.41)
        val processor = createProcessor(sampleRate = 44_100, channels = 1, encoding = C.ENCODING_PCM_FLOAT)
        processor.apply(listOf(band), preampDb = 0.0)

        val impulse = FloatArray(1024).apply { this[0] = 0.5f }
        processor.queueInput(encodePcm(impulse, C.ENCODING_PCM_FLOAT))
        val firstOut = decodePcm(processor.output, C.ENCODING_PCM_FLOAT)
        assertTrue(firstOut.any { abs(it) > 1e-4f })

        // Reconfigure to 96 kHz + flush and feed silence: output must be exact silence
        processor.configure(AudioFormat(96_000, 1, C.ENCODING_PCM_FLOAT))
        processor.flush()
        val silence = FloatArray(512)
        processor.queueInput(encodePcm(silence, C.ENCODING_PCM_FLOAT))
        val silenceOut = decodePcm(processor.output, C.ENCODING_PCM_FLOAT)
        assertTrue("Expected silence after flush, found non-zero tail", silenceOut.all { abs(it) < 1e-6f })
    }

    @Test
    fun midStreamParameterUpdateCrossfadesSmoothly() {
        val sampleRate = 48_000
        val processor = createProcessor(sampleRate = sampleRate, channels = 1, encoding = C.ENCODING_PCM_FLOAT)
        processor.apply(listOf(EqBand(FilterType.PEAK, fc = 1000.0, gainDb = -6.0, q = 1.0)), preampDb = 0.0)

        val part1 = generateSineFloat(frames = 4096, sampleRate = sampleRate, freqHz = 1000.0, amplitude = 0.25)
        processor.queueInput(encodePcm(part1, C.ENCODING_PCM_FLOAT))
        processor.output // consume

        // Sudden +6 dB flip mid-stream
        processor.apply(listOf(EqBand(FilterType.PEAK, fc = 1000.0, gainDb = 6.0, q = 1.0)), preampDb = 0.0)
        val part2 = generateSineFloat(frames = 4096, sampleRate = sampleRate, freqHz = 1000.0, amplitude = 0.25)
        processor.queueInput(encodePcm(part2, C.ENCODING_PCM_FLOAT))
        val out2 = decodePcm(processor.output, C.ENCODING_PCM_FLOAT)

        var maxJump = 0f
        for (i in 1 until out2.size) {
            val jump = abs(out2[i] - out2[i - 1])
            if (jump > maxJump) maxJump = jump
        }
        assertTrue("Expected smooth crossfade without spike, maxJump=$maxJump", maxJump < 0.25f)
    }
}
