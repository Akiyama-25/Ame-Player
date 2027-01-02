package Akari.NCM.player.core.eq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class EqResponseCalculatorTest {

    @Test
    fun emptyOrDisabledBandsReturnZeroDb() {
        val disabled = listOf(EqBand(FilterType.PEAK, fc = 1000.0, gainDb = 6.0, q = 1.4, enabled = false))
        assertEquals(0.0, EqResponseCalculator.computeMagnitudeDb(emptyList(), 1000.0), 1e-9)
        assertEquals(0.0, EqResponseCalculator.computeMagnitudeDb(disabled, 1000.0), 1e-9)
    }

    @Test
    fun peakFilterHitsTargetGainAtCenterFrequency() {
        val band = EqBand(FilterType.PEAK, fc = 1000.0, gainDb = 6.0, q = 2.0, enabled = true)
        val atCenter = EqResponseCalculator.computeMagnitudeDb(listOf(band), 1000.0, sampleRate = 48000.0)
        val farBelow = EqResponseCalculator.computeMagnitudeDb(listOf(band), 40.0, sampleRate = 48000.0)
        val farAbove = EqResponseCalculator.computeMagnitudeDb(listOf(band), 18000.0, sampleRate = 48000.0)

        assertEquals(6.0, atCenter, 0.05)
        assertTrue("Expected near 0 dB far below fc, got $farBelow", abs(farBelow) < 0.2)
        assertTrue("Expected near 0 dB far above fc, got $farAbove", abs(farAbove) < 0.2)
    }

    @Test
    fun lowAndHighShelfFollowExpectedShape() {
        val lowShelf = EqBand(FilterType.LOW_SHELF, fc = 105.0, gainDb = 5.0, q = 0.707, enabled = true)
        assertEquals(5.0, EqResponseCalculator.computeMagnitudeDb(listOf(lowShelf), 20.0), 0.35)
        assertEquals(0.0, EqResponseCalculator.computeMagnitudeDb(listOf(lowShelf), 10000.0), 0.15)

        val highShelf = EqBand(FilterType.HIGH_SHELF, fc = 6000.0, gainDb = -4.0, q = 0.707, enabled = true)
        assertEquals(0.0, EqResponseCalculator.computeMagnitudeDb(listOf(highShelf), 100.0), 0.15)
        assertEquals(-4.0, EqResponseCalculator.computeMagnitudeDb(listOf(highShelf), 18000.0), 0.6)
    }

    @Test
    fun invertedBandCancelsOriginalResponse() {
        val original = EqBand(FilterType.PEAK, fc = 3200.0, gainDb = 7.5, q = 4.2)
        val inverted = original.inverted()
        for (freq in listOf(100.0, 1000.0, 3200.0, 6000.0, 15000.0)) {
            val sum = EqResponseCalculator.computeMagnitudeDb(listOf(original, inverted), freq)
            assertEquals("Expected exact cancellation at $freq Hz", 0.0, sum, 1e-6)
        }
    }

    @Test
    fun skipsInvalidBandsCleanly() {
        val invalid = listOf(
            EqBand(FilterType.PEAK, fc = 0.0, gainDb = 6.0, q = 1.0),
            EqBand(FilterType.PEAK, fc = 24000.0, gainDb = 6.0, q = 1.0), // >= 48000 * 0.49
            EqBand(FilterType.PEAK, fc = 1000.0, gainDb = 6.0, q = 0.0),
            EqBand(FilterType.PEAK, fc = 1000.0, gainDb = 1e-6, q = 1.0)
        )
        assertEquals(0.0, EqResponseCalculator.computeMagnitudeDb(invalid, 1000.0, 48000.0), 1e-9)
    }

    @Test
    fun frequencyGridIncludesHighQBandCenterFrequency() {
        val highQ = EqBand(FilterType.PEAK, fc = 4321.5, gainDb = 9.0, q = 10.0)
        val grid = EqResponseCalculator.generateFrequencyGrid(sampleRate = 48000.0, bands = listOf(highQ), points = 64)
        assertTrue(grid.any { abs(it - 4321.5) < 1e-6 })
        assertTrue(grid.first() >= 20.0)
        assertTrue(grid.last() <= 20000.0)
        for (i in 1 until grid.size) {
            assertTrue("Grid must be strictly ascending", grid[i] > grid[i - 1])
        }
    }

    @Test
    fun analyzePreampDetectsHighBoostAndAddsHeadroom() {
        val highBoost = listOf(EqBand(FilterType.PEAK, fc = 4321.5, gainDb = 8.0, q = 10.0))
        val analysis = EqResponseCalculator.analyzePreamp(highBoost, sampleRate = 48000.0, headroomDb = 0.5)
        assertEquals(8.0, analysis.peakGainDb, 0.1)
        assertEquals(-8.5, analysis.autoPreampDb, 0.1)
        assertTrue(analysis.hasHighBoostWarning)

        val cutOnly = listOf(EqBand(FilterType.PEAK, fc = 500.0, gainDb = -5.0, q = 1.5))
        val cutAnalysis = EqResponseCalculator.analyzePreamp(cutOnly, sampleRate = 48000.0)
        assertEquals(0.0, cutAnalysis.autoPreampDb, 1e-6)
        assertFalse(cutAnalysis.hasHighBoostWarning)
    }

    @Test
    fun sampleCurveForChartAppliesPreampOffset() {
        val bands = listOf(EqBand(FilterType.PEAK, fc = 1000.0, gainDb = 4.0, q = 1.4))
        val points = EqResponseCalculator.sampleCurveForChart(bands, preampDb = -4.5, points = 64)
        val nearCenter = points.minByOrNull { abs(it.freqHz - 1000.0) }!!
        assertEquals(-0.5, nearCenter.gainDb, 0.05)
    }

    @Test
    fun resolveEffectivePreampDbCombinesAutoAndManualOffset() {
        assertEquals(
            -3.5,
            EqResponseCalculator.resolveEffectivePreampDb(
                autoPreampEnabled = true,
                autoPreampDb = -7.0,
                preampOffsetDb = 3.5,
                manualPreampDb = -10.0
            ),
            1e-6
        )
        assertEquals(
            -9.0,
            EqResponseCalculator.resolveEffectivePreampDb(
                autoPreampEnabled = true,
                autoPreampDb = -7.0,
                preampOffsetDb = -2.0,
                manualPreampDb = 0.0
            ),
            1e-6
        )
        assertEquals(
            -10.0,
            EqResponseCalculator.resolveEffectivePreampDb(
                autoPreampEnabled = false,
                autoPreampDb = -7.0,
                preampOffsetDb = 3.5,
                manualPreampDb = -10.0
            ),
            1e-6
        )
        assertEquals(
            12.0,
            EqResponseCalculator.resolveEffectivePreampDb(
                autoPreampEnabled = true,
                autoPreampDb = 4.0,
                preampOffsetDb = 20.0,
                manualPreampDb = 0.0
            ),
            1e-6
        )
    }
}
