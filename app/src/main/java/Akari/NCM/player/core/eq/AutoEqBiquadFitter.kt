package Akari.NCM.player.core.eq

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lightweight on-device AutoEQ Parametric EQ (PEQ) optimizer.
 *
 * Fits a 10-band digital RBJ biquad equalizer (1 Low Shelf + 8 Peaking + 1 High Shelf) to the
 * smoothed difference between a headphone's measured frequency response and a target curve.
 * Uses the exact same RBJ digital biquad equations as [EqResponseCalculator] and the native C++
 * DSP engine.
 */
object AutoEqBiquadFitter {

    private const val GRID_POINTS = 160
    private const val GRID_MIN_HZ = 20.0
    private const val GRID_MAX_HZ = 16000.0
    private const val REF_NORM_HZ = 500.0
    private const val NYQUIST_MARGIN = 0.49
    private const val MIN_MAG_SQ = 1e-24

    private const val MAX_PEAK_BANDS = 8
    private const val MIN_EFFECTIVE_GAIN_DB = 0.25

    data class FitResult(
        val bands: List<EqBand>,
        val rmseBeforeDb: Double,
        val rmseAfterDb: Double,
        val preampAnalysis: EqResponseCalculator.PreampAnalysis
    )

    private class MutableBand(
        val type: FilterType,
        var logFc: Double,
        var logQ: Double,
        var gainDb: Double,
        val minLogFc: Double,
        val maxLogFc: Double,
        val minLogQ: Double,
        val maxLogQ: Double,
        val minGainDb: Double,
        val maxGainDb: Double
    ) {
        fun toEqBand(): EqBand {
            val rawFc = exp(logFc)
            val roundedFc = if (rawFc < 100.0) {
                round(rawFc * 10.0) / 10.0
            } else {
                round(rawFc)
            }
            val roundedGain = round(gainDb * 10.0) / 10.0
            val roundedQ = (round(exp(logQ) * 100.0) / 100.0).coerceIn(0.4, 8.0)
            return EqBand(
                type = type,
                fc = roundedFc,
                gainDb = roundedGain,
                q = roundedQ,
                enabled = true
            )
        }
    }

    /**
     * Fits a parametric EQ to move [measuredCurve] toward [targetCurve].
     */
    fun fitToTarget(
        measuredCurve: List<EqResponseCalculator.FrequencyPoint>,
        targetCurve: SquigTargetCurve,
        sampleRate: Double = 48000.0
    ): FitResult {
        if (measuredCurve.size < 8) {
            return FitResult(
                bands = emptyList(),
                rmseBeforeDb = 0.0,
                rmseAfterDb = 0.0,
                preampAnalysis = EqResponseCalculator.PreampAnalysis(0.0, 0.0, false)
            )
        }

        val sr = sampleRate.coerceAtLeast(44100.0)
        val maxGridFreq = min(GRID_MAX_HZ, sr * NYQUIST_MARGIN)
        val lnMin = ln(GRID_MIN_HZ)
        val lnMax = ln(maxGridFreq)

        val freqs = DoubleArray(GRID_POINTS)
        val logFreqs = DoubleArray(GRID_POINTS)
        val cosW = DoubleArray(GRID_POINTS)
        val sinW = DoubleArray(GRID_POINTS)
        val cos2W = DoubleArray(GRID_POINTS)
        val sin2W = DoubleArray(GRID_POINTS)
        val weights = DoubleArray(GRID_POINTS)

        for (i in 0 until GRID_POINTS) {
            val t = i.toDouble() / (GRID_POINTS - 1).toDouble()
            val lf = lnMin + t * (lnMax - lnMin)
            val f = exp(lf)
            freqs[i] = f
            logFreqs[i] = lf
            val w = 2.0 * PI * f / sr
            cosW[i] = cos(w)
            sinW[i] = sin(w)
            cos2W[i] = cos(2.0 * w)
            sin2W[i] = sin(2.0 * w)
            weights[i] = frequencyWeight(f)
        }

        // 1. Sample measured & target curves, normalized at 500 Hz
        val measRef = SquiglinkParser.interpolateDb(measuredCurve, REF_NORM_HZ)
        val targetRef = SquiglinkTargets.evaluateDb(targetCurve, REF_NORM_HZ)
        val rawError = DoubleArray(GRID_POINTS) { i ->
            val m = SquiglinkParser.interpolateDb(measuredCurve, freqs[i]) - measRef
            val tVal = SquiglinkTargets.evaluateDb(targetCurve, freqs[i]) - targetRef
            tVal - m
        }

        // 2. Variable-octave psychoacoustic smoothing & safe treble roll-off clamping
        val smoothedError = smoothVariableOctave(logFreqs, rawError)
        val desiredEq = DoubleArray(GRID_POINTS) { i ->
            val f = freqs[i]
            val e = smoothedError[i]
            val maxBoost = when {
                f <= 5000.0 -> 9.0
                f <= 8000.0 -> 9.0 - 4.5 * ((f - 5000.0) / 3000.0)
                f <= 11000.0 -> 4.5 - 3.5 * ((f - 8000.0) / 3000.0)
                else -> 1.0
            }
            val minCut = when {
                f <= 8000.0 -> -12.0
                f <= 12000.0 -> -12.0 + 6.0 * ((f - 8000.0) / 4000.0)
                else -> -6.0
            }
            // Gently attenuate target deviation above 9 kHz where coupler artifacts dominate
            val taper = when {
                f <= 9000.0 -> 1.0
                f >= 13500.0 -> 0.0
                else -> 1.0 - (f - 9000.0) / 4500.0
            }
            (e * taper).coerceIn(minCut, maxBoost)
        }

        // Center initial desired curve by weighted mean for accurate baseline RMSE
        val initialDc = weightedMean(desiredEq, weights)
        val rmseBefore = weightedRmse(desiredEq, DoubleArray(GRID_POINTS), initialDc, weights)

        // 3. Initialize 10 bands: Low Shelf + High Shelf + 8 Greedy Peak bands
        val bands = ArrayList<MutableBand>(MAX_PEAK_BANDS + 2)
        val runningEq = DoubleArray(GRID_POINTS)
        val scratch = DoubleArray(GRID_POINTS)

        // Band 0: Low Shelf (bass region)
        val bassResidual = weightedRegionMean(desiredEq, initialDc, freqs, 20.0, 110.0)
        val lowShelf = MutableBand(
            type = FilterType.LOW_SHELF,
            logFc = ln(105.0),
            logQ = ln(0.71),
            gainDb = bassResidual.coerceIn(-10.0, 10.0),
            minLogFc = ln(40.0),
            maxLogFc = ln(220.0),
            minLogQ = ln(0.5),
            maxLogQ = ln(1.2),
            minGainDb = -10.0,
            maxGainDb = 10.0
        )
        evaluateBandInto(lowShelf, sr, cosW, sinW, cos2W, sin2W, scratch)
        addInto(runningEq, scratch, +1.0)
        bands.add(lowShelf)

        // Band 1: High Shelf (gentle treble balance)
        val trebleResidual = weightedRegionMean(
            DoubleArray(GRID_POINTS) { i -> desiredEq[i] - runningEq[i] },
            initialDc,
            freqs,
            5500.0,
            10500.0
        )
        val highShelf = MutableBand(
            type = FilterType.HIGH_SHELF,
            logFc = ln(8000.0),
            logQ = ln(0.71),
            gainDb = (trebleResidual * 0.7).coerceIn(-6.0, 6.0),
            minLogFc = ln(4500.0),
            maxLogFc = ln(11500.0),
            minLogQ = ln(0.5),
            maxLogQ = ln(1.2),
            minGainDb = -6.0,
            maxGainDb = 6.0
        )
        evaluateBandInto(highShelf, sr, cosW, sinW, cos2W, sin2W, scratch)
        addInto(runningEq, scratch, +1.0)
        bands.add(highShelf)

        // Bands 2..9: Greedy Peak initialization
        val peakMinLogFc = ln(28.0)
        val peakMaxLogFc = ln(9500.0)
        for (p in 0 until MAX_PEAK_BANDS) {
            val dc = weightedResidualMean(desiredEq, runningEq, weights)
            var bestIdx = -1
            var bestScore = 0.0
            for (i in 0 until GRID_POINTS) {
                val f = freqs[i]
                if (f < 28.0 || f > 9500.0) continue
                val res = desiredEq[i] - runningEq[i] - dc
                val score = abs(res) * weights[i]
                if (score > bestScore) {
                    bestScore = score
                    bestIdx = i
                }
            }
            if (bestIdx < 0 || bestScore < 0.15) break

            val peakRes = desiredEq[bestIdx] - runningEq[bestIdx] - dc
            val initQ = estimateLobeQ(desiredEq, runningEq, dc, logFreqs, bestIdx)
            val peakBand = MutableBand(
                type = FilterType.PEAK,
                logFc = logFreqs[bestIdx].coerceIn(peakMinLogFc, peakMaxLogFc),
                logQ = ln(initQ.coerceIn(0.6, 5.0)),
                gainDb = peakRes.coerceIn(-12.0, 9.5),
                minLogFc = ln(25.0),
                maxLogFc = ln(10000.0),
                minLogQ = ln(0.5),
                maxLogQ = ln(6.0),
                minGainDb = -12.0,
                maxGainDb = 9.5
            )
            evaluateBandInto(peakBand, sr, cosW, sinW, cos2W, sin2W, scratch)
            addInto(runningEq, scratch, +1.0)
            bands.add(peakBand)
        }

        // 4. Joint Coordinate Descent Refinement
        val gainSteps = doubleArrayOf(2.0, 0.8, 0.3, 0.1)
        val fcSteps = doubleArrayOf(0.22, 0.10, 0.04, 0.015)
        val qSteps = doubleArrayOf(0.35, 0.16, 0.07, 0.03)
        val bandCache = Array(bands.size) { DoubleArray(GRID_POINTS) }
        for (k in bands.indices) {
            evaluateBandInto(bands[k], sr, cosW, sinW, cos2W, sin2W, bandCache[k])
        }
        // Recompute exact runningEq from bandCache
        runningEq.fill(0.0)
        for (k in bands.indices) {
            addInto(runningEq, bandCache[k], +1.0)
        }

        val passes = 7
        for (pass in 0 until passes) {
            val scaleIdx = when {
                pass < 2 -> 0
                pass < 4 -> 1
                pass < 6 -> 2
                else -> 3
            }
            val gStep = gainSteps[scaleIdx]
            val fStep = fcSteps[scaleIdx]
            val qStep = qSteps[scaleIdx]

            for (k in bands.indices) {
                val band = bands[k]
                // Remove band k from running sum
                addInto(runningEq, bandCache[k], -1.0)

                var bestLoss = evaluateLoss(band, desiredEq, runningEq, weights, sr, cosW, sinW, cos2W, sin2W, scratch)
                System.arraycopy(scratch, 0, bandCache[k], 0, GRID_POINTS)

                // Optimize gain
                bestLoss = coordinateStep(
                    band, desiredEq, runningEq, weights, sr, cosW, sinW, cos2W, sin2W, scratch, bandCache[k],
                    bestLoss,
                    getter = { it.gainDb },
                    setter = { b, v -> b.gainDb = v.coerceIn(b.minGainDb, b.maxGainDb) },
                    step = gStep
                )
                // Optimize center frequency (log scale)
                bestLoss = coordinateStep(
                    band, desiredEq, runningEq, weights, sr, cosW, sinW, cos2W, sin2W, scratch, bandCache[k],
                    bestLoss,
                    getter = { it.logFc },
                    setter = { b, v -> b.logFc = v.coerceIn(b.minLogFc, b.maxLogFc) },
                    step = fStep
                )
                // Optimize Q (log scale)
                bestLoss = coordinateStep(
                    band, desiredEq, runningEq, weights, sr, cosW, sinW, cos2W, sin2W, scratch, bandCache[k],
                    bestLoss,
                    getter = { it.logQ },
                    setter = { b, v -> b.logQ = v.coerceIn(b.minLogQ, b.maxLogQ) },
                    step = qStep
                )
                // Fine gain polish after fc/q move
                coordinateStep(
                    band, desiredEq, runningEq, weights, sr, cosW, sinW, cos2W, sin2W, scratch, bandCache[k],
                    bestLoss,
                    getter = { it.gainDb },
                    setter = { b, v -> b.gainDb = v.coerceIn(b.minGainDb, b.maxGainDb) },
                    step = gStep * 0.5
                )

                // Add updated band k back
                addInto(runningEq, bandCache[k], +1.0)
            }
        }

        // 5. Prune negligible bands, round parameters, sort by frequency
        val finalBands = bands
            .map { it.toEqBand() }
            .filter { abs(it.gainDb) >= MIN_EFFECTIVE_GAIN_DB }
            .sortedBy { it.fc }

        val finalEqOnGrid = DoubleArray(GRID_POINTS) { i ->
            EqResponseCalculator.computeMagnitudeDb(finalBands, freqs[i], sr)
        }
        val finalDc = weightedResidualMean(desiredEq, finalEqOnGrid, weights)
        val rmseAfter = weightedRmse(desiredEq, finalEqOnGrid, finalDc, weights)
        val preampAnalysis = EqResponseCalculator.analyzePreamp(finalBands, sampleRate = sr)

        return FitResult(
            bands = finalBands,
            rmseBeforeDb = rmseBefore,
            rmseAfterDb = rmseAfter,
            preampAnalysis = preampAnalysis
        )
    }

    private fun coordinateStep(
        band: MutableBand,
        desired: DoubleArray,
        baseEq: DoubleArray,
        weights: DoubleArray,
        sampleRate: Double,
        cosW: DoubleArray,
        sinW: DoubleArray,
        cos2W: DoubleArray,
        sin2W: DoubleArray,
        scratch: DoubleArray,
        bestCurveOut: DoubleArray,
        currentBestLoss: Double,
        getter: (MutableBand) -> Double,
        setter: (MutableBand, Double) -> Unit,
        step: Double
    ): Double {
        var bestLoss = currentBestLoss
        val orig = getter(band)

        setter(band, orig + step)
        val plusVal = getter(band)
        var improvedPlus = false
        if (abs(plusVal - orig) > 1e-9) {
            val lossPlus = evaluateLoss(band, desired, baseEq, weights, sampleRate, cosW, sinW, cos2W, sin2W, scratch)
            if (lossPlus < bestLoss) {
                bestLoss = lossPlus
                System.arraycopy(scratch, 0, bestCurveOut, 0, GRID_POINTS)
                improvedPlus = true
            }
        }

        if (!improvedPlus) {
            setter(band, orig - step)
            val minusVal = getter(band)
            if (abs(minusVal - orig) > 1e-9) {
                val lossMinus = evaluateLoss(band, desired, baseEq, weights, sampleRate, cosW, sinW, cos2W, sin2W, scratch)
                if (lossMinus < bestLoss) {
                    bestLoss = lossMinus
                    System.arraycopy(scratch, 0, bestCurveOut, 0, GRID_POINTS)
                    return bestLoss
                }
            }
            setter(band, orig)
        }
        return bestLoss
    }

    private fun evaluateLoss(
        band: MutableBand,
        desired: DoubleArray,
        baseEq: DoubleArray,
        weights: DoubleArray,
        sampleRate: Double,
        cosW: DoubleArray,
        sinW: DoubleArray,
        cos2W: DoubleArray,
        sin2W: DoubleArray,
        bandOut: DoubleArray
    ): Double {
        evaluateBandInto(band, sampleRate, cosW, sinW, cos2W, sin2W, bandOut)

        // Compute optimal DC offset analytically: mean_w(desired - (baseEq + bandOut))
        var sumW = 0.0
        var sumWDiff = 0.0
        for (i in 0 until GRID_POINTS) {
            val w = weights[i]
            if (w <= 0.0) continue
            val diff = desired[i] - (baseEq[i] + bandOut[i])
            sumW += w
            sumWDiff += w * diff
        }
        val dc = if (sumW > 0.0) sumWDiff / sumW else 0.0

        var mse = 0.0
        for (i in 0 until GRID_POINTS) {
            val w = weights[i]
            if (w <= 0.0) continue
            val err = desired[i] - (baseEq[i] + bandOut[i]) - dc
            mse += w * err * err
        }
        mse = if (sumW > 0.0) mse / sumW else 0.0

        // Mild acoustic regularization: discourage needlessly narrow high-Q filters and extreme boost
        val q = exp(band.logQ)
        val qPenalty = if (q > 4.2) 0.04 * (q - 4.2) * (q - 4.2) else 0.0
        val boostPenalty = if (band.gainDb > 6.5) 0.02 * (band.gainDb - 6.5) * (band.gainDb - 6.5) else 0.0
        return mse + qPenalty + boostPenalty
    }

    private fun evaluateBandInto(
        band: MutableBand,
        sampleRate: Double,
        cosW: DoubleArray,
        sinW: DoubleArray,
        cos2W: DoubleArray,
        sin2W: DoubleArray,
        out: DoubleArray
    ) {
        if (abs(band.gainDb) < 1e-4) {
            out.fill(0.0)
            return
        }
        val fc = exp(band.logFc).coerceIn(15.0, sampleRate * NYQUIST_MARGIN)
        val q = exp(band.logQ).coerceAtLeast(0.1)
        val a = 10.0.pow(band.gainDb / 40.0)
        val w0 = 2.0 * PI * fc / sampleRate
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * q)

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

        for (i in 0 until GRID_POINTS) {
            val cw = cosW[i]
            val sw = sinW[i]
            val c2w = cos2W[i]
            val s2w = sin2W[i]
            val numRe = b0 + b1 * cw + b2 * c2w
            val numIm = -(b1 * sw + b2 * s2w)
            val denRe = a0 + a1 * cw + a2 * c2w
            val denIm = -(a1 * sw + a2 * s2w)
            val numSq = numRe * numRe + numIm * numIm
            val denSq = (denRe * denRe + denIm * denIm).coerceAtLeast(MIN_MAG_SQ)
            val magSq = (numSq / denSq).coerceAtLeast(MIN_MAG_SQ)
            out[i] = 10.0 * log10(magSq)
        }
    }

    private fun frequencyWeight(freqHz: Double): Double = when {
        freqHz <= 6000.0 -> 1.0
        freqHz <= 8000.0 -> 1.0 - 0.55 * ((freqHz - 6000.0) / 2000.0)
        freqHz <= 10500.0 -> 0.45 - 0.35 * ((freqHz - 8000.0) / 2500.0)
        freqHz <= 12500.0 -> 0.10 * (1.0 - (freqHz - 10500.0) / 2000.0)
        else -> 0.0
    }

    private fun smoothVariableOctave(logFreqs: DoubleArray, values: DoubleArray): DoubleArray {
        val out = DoubleArray(values.size)
        val ln2 = ln(2.0)
        for (i in values.indices) {
            val f = exp(logFreqs[i])
            val octaveFraction = when {
                f < 1500.0 -> 1.0 / 12.0
                f < 5500.0 -> 1.0 / 6.0
                else -> 1.0 / 3.0
            }
            val sigma = (octaveFraction * ln2) * 0.5
            val inv2SigmaSq = 1.0 / (2.0 * sigma * sigma)
            val maxDist = sigma * 3.0

            var sumW = 0.0
            var sumV = 0.0
            for (j in values.indices) {
                val d = abs(logFreqs[j] - logFreqs[i])
                if (d > maxDist) continue
                val w = exp(-d * d * inv2SigmaSq)
                sumW += w
                sumV += w * values[j]
            }
            out[i] = if (sumW > 0.0) sumV / sumW else values[i]
        }
        return out
    }

    private fun estimateLobeQ(
        desired: DoubleArray,
        runningEq: DoubleArray,
        dc: Double,
        logFreqs: DoubleArray,
        peakIdx: Int
    ): Double {
        val peakVal = desired[peakIdx] - runningEq[peakIdx] - dc
        val halfTarget = abs(peakVal) * 0.5
        val sign = if (peakVal >= 0.0) 1.0 else -1.0

        var leftIdx = peakIdx
        while (leftIdx > 0) {
            val v = (desired[leftIdx] - runningEq[leftIdx] - dc) * sign
            if (v < halfTarget) break
            leftIdx--
        }
        var rightIdx = peakIdx
        while (rightIdx < desired.lastIndex) {
            val v = (desired[rightIdx] - runningEq[rightIdx] - dc) * sign
            if (v < halfTarget) break
            rightIdx++
        }
        val bwOctaves = ((logFreqs[rightIdx] - logFreqs[leftIdx]) / ln(2.0)).coerceIn(0.25, 2.5)
        // Approximate Q from bandwidth in octaves: Q ~= sqrt(2^BW) / (2^BW - 1)
        val pow2 = 2.0.pow(bwOctaves)
        return (sqrt(pow2) / max(0.05, pow2 - 1.0)).coerceIn(0.7, 4.5)
    }

    private fun weightedMean(values: DoubleArray, weights: DoubleArray): Double {
        var sumW = 0.0
        var sumV = 0.0
        for (i in values.indices) {
            sumW += weights[i]
            sumV += weights[i] * values[i]
        }
        return if (sumW > 0.0) sumV / sumW else 0.0
    }

    private fun weightedResidualMean(
        desired: DoubleArray,
        eq: DoubleArray,
        weights: DoubleArray
    ): Double {
        var sumW = 0.0
        var sumV = 0.0
        for (i in desired.indices) {
            val w = weights[i]
            sumW += w
            sumV += w * (desired[i] - eq[i])
        }
        return if (sumW > 0.0) sumV / sumW else 0.0
    }

    private fun weightedRegionMean(
        values: DoubleArray,
        offset: Double,
        freqs: DoubleArray,
        minHz: Double,
        maxHz: Double
    ): Double {
        var count = 0
        var sum = 0.0
        for (i in values.indices) {
            if (freqs[i] in minHz..maxHz) {
                sum += values[i] - offset
                count++
            }
        }
        return if (count > 0) sum / count else 0.0
    }

    private fun weightedRmse(
        desired: DoubleArray,
        eq: DoubleArray,
        dc: Double,
        weights: DoubleArray
    ): Double {
        var sumW = 0.0
        var sumSq = 0.0
        for (i in desired.indices) {
            val w = weights[i]
            if (w <= 0.0) continue
            val e = desired[i] - eq[i] - dc
            sumW += w
            sumSq += w * e * e
        }
        return if (sumW > 0.0) sqrt(sumSq / sumW) else 0.0
    }

    private fun addInto(acc: DoubleArray, delta: DoubleArray, scale: Double) {
        for (i in acc.indices) {
            acc[i] += delta[i] * scale
        }
    }
}
