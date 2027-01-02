package Akari.NCM.player.core.eq

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object EqResponseCalculator {

    private const val MIN_FREQ_HZ = 20.0
    private const val MAX_FREQ_HZ = 20000.0
    private const val MIN_Q = 0.01
    private const val MIN_GAIN_DB = 1e-4
    private const val NYQUIST_MARGIN = 0.49
    private const val MIN_MAG_SQ = 1e-24

    data class PreampAnalysis(
        val autoPreampDb: Double,
        val peakGainDb: Double,
        val hasHighBoostWarning: Boolean
    )

    data class FrequencyPoint(
        val freqHz: Double,
        val gainDb: Double
    )

    private data class BiquadCoeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a0: Double,
        val a1: Double,
        val a2: Double
    )

    private fun isBandEffective(band: EqBand, sampleRate: Double): Boolean {
        return band.enabled &&
            sampleRate > 0.0 &&
            band.fc.isFinite() &&
            band.fc > 0.0 &&
            band.fc < sampleRate * NYQUIST_MARGIN &&
            band.q.isFinite() &&
            band.q > MIN_Q &&
            band.gainDb.isFinite() &&
            abs(band.gainDb) >= MIN_GAIN_DB
    }

    private fun computeRbjCoeffs(band: EqBand, sampleRate: Double): BiquadCoeffs {
        val a = 10.0.pow(band.gainDb / 40.0)
        val w0 = 2.0 * PI * band.fc / sampleRate
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * band.q)

        return when (band.type) {
            FilterType.PEAK -> BiquadCoeffs(
                b0 = 1.0 + alpha * a,
                b1 = -2.0 * cosW0,
                b2 = 1.0 - alpha * a,
                a0 = 1.0 + alpha / a,
                a1 = -2.0 * cosW0,
                a2 = 1.0 - alpha / a
            )

            FilterType.LOW_SHELF -> {
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                BiquadCoeffs(
                    b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha),
                    b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0),
                    b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha),
                    a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha,
                    a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0),
                    a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
                )
            }

            FilterType.HIGH_SHELF -> {
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                BiquadCoeffs(
                    b0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha),
                    b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0),
                    b2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha),
                    a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha,
                    a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0),
                    a2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
                )
            }
        }
    }

    /**
     * Computes the cascaded digital RBJ biquad magnitude response (in dB) at [freqHz].
     * Mirrors the native C++ `parametric-eq.cpp` filter formulation.
     */
    fun computeMagnitudeDb(
        bands: List<EqBand>,
        freqHz: Double,
        sampleRate: Double = 48000.0
    ): Double {
        if (bands.isEmpty() || sampleRate <= 0.0 || freqHz <= 0.0) return 0.0
        val clampedFreq = min(freqHz, sampleRate * NYQUIST_MARGIN)
        val w = 2.0 * PI * clampedFreq / sampleRate
        val cosW = cos(w)
        val sinW = sin(w)
        val cos2W = cos(2.0 * w)
        val sin2W = sin(2.0 * w)

        var totalDb = 0.0
        for (band in bands) {
            if (!isBandEffective(band, sampleRate)) continue
            val c = computeRbjCoeffs(band, sampleRate)
            val numRe = c.b0 + c.b1 * cosW + c.b2 * cos2W
            val numIm = -(c.b1 * sinW + c.b2 * sin2W)
            val denRe = c.a0 + c.a1 * cosW + c.a2 * cos2W
            val denIm = -(c.a1 * sinW + c.a2 * sin2W)

            val numSq = numRe * numRe + numIm * numIm
            val denSq = (denRe * denRe + denIm * denIm).coerceAtLeast(MIN_MAG_SQ)
            val magSq = (numSq / denSq).coerceAtLeast(MIN_MAG_SQ)
            totalDb += 10.0 * log10(magSq)
        }
        return totalDb
    }

    /**
     * Generates a sorted log-spaced frequency grid merged with all active band center frequencies
     * so narrow high-Q peaks/notches are accurately sampled.
     */
    fun generateFrequencyGrid(
        sampleRate: Double = 48000.0,
        bands: List<EqBand> = emptyList(),
        points: Int = 256
    ): DoubleArray {
        val maxFreq = min(MAX_FREQ_HZ, sampleRate * NYQUIST_MARGIN).coerceAtLeast(MIN_FREQ_HZ)
        val count = points.coerceAtLeast(2)
        val lnMin = ln(MIN_FREQ_HZ)
        val lnMax = ln(maxFreq)

        val freqs = ArrayList<Double>(count + bands.size)
        for (i in 0 until count) {
            val f = when (i) {
                0 -> MIN_FREQ_HZ
                count - 1 -> maxFreq
                else -> {
                    val t = i.toDouble() / (count - 1).toDouble()
                    exp(lnMin + t * (lnMax - lnMin)).coerceIn(MIN_FREQ_HZ, maxFreq)
                }
            }
            freqs.add(f)
        }

        for (band in bands) {
            if (isBandEffective(band, sampleRate) && band.fc in MIN_FREQ_HZ..maxFreq) {
                freqs.add(band.fc)
            }
        }

        freqs.sort()
        val deduped = ArrayList<Double>(freqs.size)
        for (f in freqs) {
            if (deduped.isEmpty() || abs(f - deduped.last()) > 1e-6) {
                deduped.add(f)
            }
        }
        return deduped.toDoubleArray()
    }

    /**
     * Analyzes peak boost across the audible spectrum and computes safe auto-preamp attenuation.
     */
    fun analyzePreamp(
        bands: List<EqBand>,
        sampleRate: Double = 48000.0,
        headroomDb: Double = 0.5,
        highBoostThresholdDb: Double = 6.0
    ): PreampAnalysis {
        val effectiveBands = bands.filter { isBandEffective(it, sampleRate) }
        if (effectiveBands.isEmpty()) {
            return PreampAnalysis(
                autoPreampDb = 0.0,
                peakGainDb = 0.0,
                hasHighBoostWarning = false
            )
        }

        val grid = generateFrequencyGrid(sampleRate = sampleRate, bands = effectiveBands, points = 256)
        var peakDb = Double.NEGATIVE_INFINITY
        for (f in grid) {
            val g = computeMagnitudeDb(effectiveBands, f, sampleRate)
            if (g > peakDb) peakDb = g
        }
        if (!peakDb.isFinite()) peakDb = 0.0

        val positivePeak = max(0.0, peakDb)
        val autoPreampDb = if (positivePeak > MIN_GAIN_DB) {
            -(positivePeak + headroomDb.coerceAtLeast(0.0))
        } else {
            0.0
        }

        return PreampAnalysis(
            autoPreampDb = autoPreampDb,
            peakGainDb = peakDb,
            hasHighBoostWarning = positivePeak > highBoostThresholdDb
        )
    }

    /**
     * Resolves the effective preamp gain (in dB) applied before the biquad chain.
     * When [autoPreampEnabled] is true, adds the user's [preampOffsetDb] on top of [autoPreampDb].
     * When false, uses [manualPreampDb] directly.
     */
    fun resolveEffectivePreampDb(
        autoPreampEnabled: Boolean,
        autoPreampDb: Double,
        preampOffsetDb: Double,
        manualPreampDb: Double
    ): Double {
        val safeAuto = if (autoPreampDb.isFinite()) autoPreampDb else 0.0
        val safeOffset = if (preampOffsetDb.isFinite()) preampOffsetDb.coerceIn(-12.0, 12.0) else 0.0
        val safeManual = if (manualPreampDb.isFinite()) manualPreampDb.coerceIn(-24.0, 12.0) else 0.0
        val raw = if (autoPreampEnabled) safeAuto + safeOffset else safeManual
        return raw.coerceIn(-24.0, 12.0)
    }

    /**
     * Samples the effective frequency response curve (including [preampDb]) for UI chart rendering.
     */
    fun sampleCurveForChart(
        bands: List<EqBand>,
        preampDb: Double = 0.0,
        sampleRate: Double = 48000.0,
        points: Int = 128
    ): List<FrequencyPoint> {
        val grid = generateFrequencyGrid(sampleRate = sampleRate, bands = bands, points = points)
        return grid.map { freq ->
            FrequencyPoint(
                freqHz = freq,
                gainDb = computeMagnitudeDb(bands, freq, sampleRate) + preampDb
            )
        }
    }
}
