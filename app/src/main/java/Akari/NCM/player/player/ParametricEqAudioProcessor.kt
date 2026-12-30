package Akari.NCM.player.player

import Akari.NCM.player.core.eq.EqBackend
import Akari.NCM.player.core.eq.EqBand
import Akari.NCM.player.core.eq.FilterType
import Akari.NCM.player.core.eq.NativeEqBridge
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Media3 [BaseAudioProcessor] implementing a 32-band double-precision parametric EQ.
 *
 * Uses the native C++17 `decent_usb_audio` DSP engine via [NativeEqBridge] when loaded
 * (and [useNativeIfAvailable] is true), otherwise falls back to an equivalent pure-Kotlin
 * double-precision TDF-II RBJ biquad engine with 8 ms dual-bank crossfade, soft limiter,
 * and xorshift64* TPDF dither.
 */
@UnstableApi
class ParametricEqAudioProcessor(
    private val useNativeIfAvailable: Boolean = true
) : BaseAudioProcessor(), EqBackend {

    companion object {
        private const val MAX_BANDS = 32
        private const val MAX_CHANNELS = 8
        private const val MIN_Q = 0.01
        private const val MIN_GAIN_DB = 1e-4
        private const val NYQUIST_MARGIN = 0.49
        private const val DENORMAL_THRESHOLD = 1e-25
        private const val CROSSFADE_MS = 8.0
        private const val SOFT_LIMIT_THRESHOLD = 0.999
        private const val SOFT_LIMIT_HEADROOM = 1.0 - SOFT_LIMIT_THRESHOLD

        private const val SCALE_16 = 32768.0
        private const val MAX_16 = 32767L
        private const val MIN_16 = -32768L

        private const val SCALE_24 = 8388608.0
        private const val MAX_24 = 8388607L
        private const val MIN_24 = -8388608L

        private const val SCALE_32 = 2147483648.0
        private const val MAX_32 = 2147483647L
        private const val MIN_32 = -2147483648L

        private fun isEncodingSupported(encoding: Int): Boolean = when (encoding) {
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_24BIT,
            C.ENCODING_PCM_32BIT,
            C.ENCODING_PCM_FLOAT -> true
            else -> false
        }

        private fun softLimit(x: Double): Double {
            if (x > SOFT_LIMIT_THRESHOLD) {
                val excess = (x - SOFT_LIMIT_THRESHOLD) / SOFT_LIMIT_HEADROOM
                return (SOFT_LIMIT_THRESHOLD + SOFT_LIMIT_HEADROOM * tanh(excess)).coerceIn(-1.0, 1.0)
            }
            if (x < -SOFT_LIMIT_THRESHOLD) {
                val excess = (-x - SOFT_LIMIT_THRESHOLD) / SOFT_LIMIT_HEADROOM
                return -(SOFT_LIMIT_THRESHOLD + SOFT_LIMIT_HEADROOM * tanh(excess)).coerceIn(-1.0, 1.0)
            }
            return x
        }
    }

    private data class BiquadCoeffs(
        val b0: Double = 1.0,
        val b1: Double = 0.0,
        val b2: Double = 0.0,
        val a1: Double = 0.0,
        val a2: Double = 0.0
    )

    private class FilterBank(maxBands: Int = MAX_BANDS, maxChannels: Int = MAX_CHANNELS) {
        var count: Int = 0
        var preampLinear: Double = 1.0
        val coeffs = Array(maxBands) { BiquadCoeffs() }
        // TDF-II states: flat [band * MAX_CHANNELS + ch]
        val z1 = DoubleArray(maxBands * maxChannels)
        val z2 = DoubleArray(maxBands * maxChannels)

        fun resetStates() {
            z1.fill(0.0)
            z2.fill(0.0)
        }

        fun copyFrom(other: FilterBank) {
            count = other.count
            preampLinear = other.preampLinear
            for (i in 0 until other.count) {
                coeffs[i] = other.coeffs[i]
            }
            System.arraycopy(other.z1, 0, z1, 0, z1.size)
            System.arraycopy(other.z2, 0, z2, 0, z2.size)
        }

        fun processSample(sample: Double, ch: Int): Double {
            var y = sample * preampLinear
            for (b in 0 until count) {
                val c = coeffs[b]
                val idx = b * MAX_CHANNELS + ch
                val s1 = z1[idx]
                val s2 = z2[idx]
                val out = c.b0 * y + s1
                var nextS1 = c.b1 * y - c.a1 * out + s2
                var nextS2 = c.b2 * y - c.a2 * out
                if (abs(nextS1) < DENORMAL_THRESHOLD) nextS1 = 0.0
                if (abs(nextS2) < DENORMAL_THRESHOLD) nextS2 = 0.0
                z1[idx] = nextS1
                z2[idx] = nextS2
                y = out
            }
            return y
        }
    }

    private data class EqParams(
        val enabled: Boolean,
        val preampDb: Double,
        val bands: List<EqBand>
    )

    private val lock = Any()

    @Volatile
    private var desiredParams = EqParams(enabled = false, preampDb = 0.0, bands = emptyList())

    @Volatile
    private var appliedVersion: Long = 0L

    @Volatile
    private var desiredVersion: Long = 0L

    @Volatile
    private var nativeHandle: Long = 0L

    private var activeBank = FilterBank()
    private var targetBank = FilterBank()
    private var hasInitializedBank = false
    private var crossfadeRemaining = 0
    private var crossfadeTotal = 0

    private var configuredSampleRate = 0
    private var configuredChannels = 0
    private var configuredEncoding = C.ENCODING_INVALID

    private var rngState: Long = 0x9E3779B97F4A7C15UL.toLong()
    private var passthroughScratch = ByteArray(0)

    private val canUseNative: Boolean
        get() = useNativeIfAvailable && NativeEqBridge.isNativeLoaded

    override fun apply(bands: List<EqBand>, preampDb: Double) {
        val safeBands = bands.filter {
            it.enabled && it.fc.isFinite() && it.fc > 0.0 &&
                it.q.isFinite() && it.q > MIN_Q &&
                it.gainDb.isFinite() && abs(it.gainDb) >= MIN_GAIN_DB
        }.take(MAX_BANDS)
        val safePreamp = if (preampDb.isFinite()) preampDb.coerceIn(-48.0, 24.0) else 0.0
        val effectiveEnabled = safeBands.isNotEmpty() || abs(safePreamp) >= MIN_GAIN_DB

        synchronized(lock) {
            desiredParams = EqParams(
                enabled = effectiveEnabled,
                preampDb = if (effectiveEnabled) safePreamp else 0.0,
                bands = if (effectiveEnabled) safeBands else emptyList()
            )
            desiredVersion++
        }
    }

    override fun bypass() {
        synchronized(lock) {
            if (!desiredParams.enabled && desiredParams.bands.isEmpty() && desiredParams.preampDb == 0.0) {
                return
            }
            desiredParams = EqParams(enabled = false, preampDb = 0.0, bands = emptyList())
            desiredVersion++
        }
    }

    /**
     * Releases any native DSP instance allocated by this processor.
     */
    fun release() {
        synchronized(lock) {
            destroyNativeHandleLocked()
            activeBank.resetStates()
            targetBank.resetStates()
            hasInitializedBank = false
            crossfadeRemaining = 0
            crossfadeTotal = 0
        }
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (!isEncodingSupported(inputAudioFormat.encoding) ||
            inputAudioFormat.sampleRate <= 0 ||
            inputAudioFormat.channelCount <= 0
        ) {
            return AudioFormat.NOT_SET
        }

        synchronized(lock) {
            val formatChanged = configuredSampleRate != inputAudioFormat.sampleRate ||
                configuredChannels != inputAudioFormat.channelCount ||
                configuredEncoding != inputAudioFormat.encoding

            configuredSampleRate = inputAudioFormat.sampleRate
            configuredChannels = inputAudioFormat.channelCount
            configuredEncoding = inputAudioFormat.encoding

            if (canUseNative) {
                val handle = ensureNativeHandleLocked()
                if (handle != 0L) {
                    NativeEqBridge.nativeConfigureInstance(
                        handle,
                        inputAudioFormat.sampleRate,
                        inputAudioFormat.channelCount,
                        inputAudioFormat.encoding
                    )
                }
            }

            if (formatChanged) {
                activeBank.resetStates()
                targetBank.resetStates()
                crossfadeRemaining = 0
                crossfadeTotal = 0
                hasInitializedBank = false
                appliedVersion = -1L
            }
        }
        return inputAudioFormat
    }

    override fun onFlush() {
        synchronized(lock) {
            val handle = nativeHandle
            if (handle != 0L) {
                NativeEqBridge.nativeResetInstance(handle)
            }
            activeBank.resetStates()
            targetBank.resetStates()
            crossfadeRemaining = 0
            crossfadeTotal = 0
            // Next buffer should apply latest desired parameters cleanly without crossfading silence
            hasInitializedBank = false
            appliedVersion = -1L
        }
    }

    override fun onReset() {
        release()
        configuredSampleRate = 0
        configuredChannels = 0
        configuredEncoding = C.ENCODING_INVALID
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val params = desiredParams
        if (!params.enabled) {
            // Zero-overhead byte-for-byte passthrough
            val out = replaceOutputBuffer(remaining)
            out.order(ByteOrder.LITTLE_ENDIAN)
            out.put(inputBuffer)
            out.flip()
            return
        }

        val handle = if (canUseNative) {
            synchronized(lock) { nativeHandle }
        } else {
            0L
        }

        if (handle != 0L && inputBuffer.isDirect) {
            val out = replaceOutputBuffer(remaining)
            out.order(ByteOrder.LITTLE_ENDIAN)
            val inputSlice = inputBuffer.slice()
            val processed = NativeEqBridge.nativeProcessDirectBuffer(handle, inputSlice, out, remaining)
            if (processed) {
                inputBuffer.position(inputBuffer.position() + remaining)
                out.position(remaining)
                out.flip()
                return
            }
            // Native engine reported bypassed/no-op: copy exact bytes through
            out.clear()
            out.put(inputBuffer)
            out.flip()
            return
        }

        // Pure-Kotlin double-precision TDF-II fallback (or non-direct ByteBuffer in JVM tests)
        val out = replaceOutputBuffer(remaining)
        out.order(ByteOrder.LITTLE_ENDIAN)
        val inOrder = inputBuffer.order()
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)

        try {
            processJvmFallback(inputBuffer, out, remaining)
        } finally {
            inputBuffer.order(inOrder)
        }
        out.flip()
    }

    private fun processJvmFallback(input: ByteBuffer, output: ByteBuffer, byteCount: Int) {
        val sampleRate = configuredSampleRate
        val channels = configuredChannels.coerceAtLeast(1)
        val encoding = configuredEncoding
        if (sampleRate <= 0 || !isEncodingSupported(encoding) || channels > MAX_CHANNELS) {
            output.put(input)
            return
        }

        val bytesPerSample = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT,
            C.ENCODING_PCM_FLOAT -> 4
            else -> {
                output.put(input)
                return
            }
        }
        val bytesPerFrame = bytesPerSample * channels
        val totalFrames = byteCount / bytesPerFrame
        if (totalFrames <= 0) {
            output.put(input)
            return
        }

        synchronized(lock) {
            syncJvmBanksLocked(sampleRate)

            if (!hasInitializedBank || (activeBank.count == 0 && activeBank.preampLinear == 1.0 && crossfadeRemaining <= 0)) {
                output.put(input)
                return
            }

            val startPos = input.position()
            for (frame in 0 until totalFrames) {
                val isCrossfading = crossfadeRemaining > 0 && crossfadeTotal > 0
                val mixTarget = if (isCrossfading) {
                    1.0 - (crossfadeRemaining.toDouble() / crossfadeTotal.toDouble())
                } else {
                    0.0
                }
                val mixActive = 1.0 - mixTarget

                for (ch in 0 until channels) {
                    val sampleOffset = startPos + frame * bytesPerFrame + ch * bytesPerSample
                    val x = readSampleAsDouble(input, sampleOffset, encoding)
                    val processed = if (isCrossfading) {
                        val yOld = activeBank.processSample(x, ch)
                        val yNew = targetBank.processSample(x, ch)
                        yOld * mixActive + yNew * mixTarget
                    } else {
                        activeBank.processSample(x, ch)
                    }
                    val limited = softLimit(processed)
                    writeSampleFromDouble(output, limited, encoding)
                }

                if (isCrossfading) {
                    crossfadeRemaining--
                    if (crossfadeRemaining <= 0) {
                        activeBank.copyFrom(targetBank)
                        crossfadeTotal = 0
                    }
                }
            }

            val consumed = totalFrames * bytesPerFrame
            input.position(startPos + consumed)
            val trailing = byteCount - consumed
            if (trailing > 0) {
                if (passthroughScratch.size < trailing) {
                    passthroughScratch = ByteArray(trailing)
                }
                input.get(passthroughScratch, 0, trailing)
                output.put(passthroughScratch, 0, trailing)
            }
        }
    }

    private fun syncJvmBanksLocked(sampleRate: Int) {
        if (appliedVersion == desiredVersion && hasInitializedBank) return
        val params = desiredParams
        appliedVersion = desiredVersion

        if (!hasInitializedBank) {
            populateBank(activeBank, params, sampleRate.toDouble())
            activeBank.resetStates()
            hasInitializedBank = true
            crossfadeRemaining = 0
            crossfadeTotal = 0
            return
        }

        // Start 8ms crossfade from activeBank -> targetBank
        populateBank(targetBank, params, sampleRate.toDouble())
        System.arraycopy(activeBank.z1, 0, targetBank.z1, 0, activeBank.z1.size)
        System.arraycopy(activeBank.z2, 0, targetBank.z2, 0, activeBank.z2.size)
        val fadeFrames = ((sampleRate * CROSSFADE_MS) / 1000.0).toInt().coerceAtLeast(16)
        crossfadeTotal = fadeFrames
        crossfadeRemaining = fadeFrames
    }

    private fun populateBank(bank: FilterBank, params: EqParams, sampleRate: Double) {
        if (!params.enabled) {
            bank.count = 0
            bank.preampLinear = 1.0
            return
        }
        bank.preampLinear = 10.0.pow(params.preampDb / 20.0)
        var outCount = 0
        for (band in params.bands) {
            if (outCount >= MAX_BANDS) break
            if (!band.enabled ||
                !band.fc.isFinite() || band.fc <= 0.0 || band.fc >= sampleRate * NYQUIST_MARGIN ||
                !band.q.isFinite() || band.q <= MIN_Q ||
                !band.gainDb.isFinite() || abs(band.gainDb) < MIN_GAIN_DB
            ) {
                continue
            }
            bank.coeffs[outCount++] = computeRbjCoeffs(band, sampleRate)
        }
        bank.count = outCount
    }

    private fun computeRbjCoeffs(band: EqBand, sampleRate: Double): BiquadCoeffs {
        val a = 10.0.pow(band.gainDb / 40.0)
        val w0 = 2.0 * PI * band.fc / sampleRate
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * band.q)

        val b0: Double
        val b1: Double
        val b2: Double
        val a0: Double
        val a1: Double
        val a2: Double

        when (band.type) {
            FilterType.PEAK -> {
                b0 = 1.0 + alpha * a
                b1 = -2.0 * cosW0
                b2 = 1.0 - alpha * a
                a0 = 1.0 + alpha / a
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha / a
            }
            FilterType.LOW_SHELF -> {
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
                b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
                b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
                a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
                a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
                a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
            FilterType.HIGH_SHELF -> {
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)
                b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
                b2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)
                a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
                a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
                a2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
        }

        val invA0 = 1.0 / a0
        return BiquadCoeffs(
            b0 = b0 * invA0,
            b1 = b1 * invA0,
            b2 = b2 * invA0,
            a1 = a1 * invA0,
            a2 = a2 * invA0
        )
    }

    private fun readSampleAsDouble(buf: ByteBuffer, offset: Int, encoding: Int): Double = when (encoding) {
        C.ENCODING_PCM_16BIT -> buf.getShort(offset).toDouble() / SCALE_16
        C.ENCODING_PCM_24BIT -> {
            val b0 = buf.get(offset).toInt() and 0xFF
            val b1 = buf.get(offset + 1).toInt() and 0xFF
            val b2 = buf.get(offset + 2).toInt()
            val sample = (b2 shl 16) or (b1 shl 8) or b0
            sample.toDouble() / SCALE_24
        }
        C.ENCODING_PCM_32BIT -> buf.getInt(offset).toDouble() / SCALE_32
        C.ENCODING_PCM_FLOAT -> {
            val f = buf.getFloat(offset).toDouble()
            if (f.isFinite()) f else 0.0
        }
        else -> 0.0
    }

    private fun writeSampleFromDouble(out: ByteBuffer, value: Double, encoding: Int) {
        when (encoding) {
            C.ENCODING_PCM_16BIT -> {
                val scaled = value * SCALE_16 + nextTpdfDither()
                val clamped = scaled.roundToLong().coerceIn(MIN_16, MAX_16).toShort()
                out.putShort(clamped)
            }
            C.ENCODING_PCM_24BIT -> {
                val scaled = value * SCALE_24 + nextTpdfDither()
                val clamped = scaled.roundToLong().coerceIn(MIN_24, MAX_24).toInt()
                out.put((clamped and 0xFF).toByte())
                out.put(((clamped ushr 8) and 0xFF).toByte())
                out.put(((clamped ushr 16) and 0xFF).toByte())
            }
            C.ENCODING_PCM_32BIT -> {
                val scaled = value * SCALE_32 + nextTpdfDither()
                val clamped = scaled.roundToLong().coerceIn(MIN_32, MAX_32).toInt()
                out.putInt(clamped)
            }
            C.ENCODING_PCM_FLOAT -> out.putFloat(value.toFloat())
        }
    }

    private fun nextUniform(): Double {
        var x = rngState
        x = x xor (x ushr 12)
        x = x xor (x shl 25)
        x = x xor (x ushr 27)
        rngState = x
        val v = (x * 0x2545F4914F6CDD1DUL.toLong()) ushr 11
        return v.toDouble() * (1.0 / (1L shl 53).toDouble())
    }

    private fun nextTpdfDither(): Double = nextUniform() - nextUniform()

    private fun ensureNativeHandleLocked(): Long {
        if (nativeHandle == 0L && canUseNative) {
            nativeHandle = NativeEqBridge.nativeCreateInstance()
        }
        return nativeHandle
    }

    private fun destroyNativeHandleLocked() {
        val handle = nativeHandle
        if (handle != 0L) {
            nativeHandle = 0L
            NativeEqBridge.nativeDestroyInstance(handle)
        }
    }
}
