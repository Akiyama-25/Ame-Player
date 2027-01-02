package Akari.NCM.player.core.eq

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GraphicEqTest {

    @Before
    fun setUp() {
        EqPrefs.resetForTesting()
    }

    @After
    fun tearDown() {
        EqPrefs.resetForTesting()
    }

    @Test
    fun defaults_defineTenStandardOctaveBands() {
        assertEquals(10, GraphicEqDefaults.BAND_COUNT)
        assertEquals(10, GraphicEqDefaults.FREQUENCIES_HZ.size)
        assertEquals(10, GraphicEqDefaults.FREQUENCY_LABELS.size)
        assertEquals(10, GraphicEqDefaults.FLAT_GAINS.size)
        assertEquals(31.0, GraphicEqDefaults.FREQUENCIES_HZ.first(), 1e-6)
        assertEquals(16000.0, GraphicEqDefaults.FREQUENCIES_HZ.last(), 1e-6)
        assertTrue(GraphicEqDefaults.FLAT_GAINS.all { it == 0.0 })
    }

    @Test
    fun normalizeAndSnap_handlesEdgeValuesCleanly() {
        val normalized = GraphicEqDefaults.normalizeGains(
            listOf(25.0, -30.0, Double.NaN, Double.POSITIVE_INFINITY, 0.02, -0.02, 3.5)
        )
        assertEquals(10, normalized.size)
        assertEquals(12.0, normalized[0], 1e-6)
        assertEquals(-12.0, normalized[1], 1e-6)
        assertEquals(0.0, normalized[2], 1e-6)
        assertEquals(0.0, normalized[3], 1e-6)
        assertEquals(0.0, normalized[4], 1e-6)
        assertEquals(0.0, normalized[5], 1e-6)
        assertEquals(3.5, normalized[6], 1e-6)
        assertEquals(0.0, normalized[9], 1e-6)

        assertEquals(3.5, GraphicEqDefaults.snapGainDb(3.4), 1e-6)
        assertEquals(-2.0, GraphicEqDefaults.snapGainDb(-2.1), 1e-6)
        assertEquals(0.0, GraphicEqDefaults.snapGainDb(-0.15), 1e-6)
        assertEquals(12.0, GraphicEqDefaults.snapGainDb(18.0), 1e-6)
        assertEquals(-12.0, GraphicEqDefaults.snapGainDb(-18.0), 1e-6)
    }

    @Test
    fun toEqBands_producesAccurateFrequencyResponseAndPreampAnalysis() {
        val gains = MutableList(GraphicEqDefaults.BAND_COUNT) { 0.0 }.apply {
            this[5] = 6.0 // 1 kHz +6 dB
        }

        val allBands = GraphicEqDefaults.toEqBands(gains, includeZeroBands = true)
        assertEquals(10, allBands.size)
        assertTrue(allBands.all { it.type == FilterType.PEAK && it.q == GraphicEqDefaults.DEFAULT_Q })

        val nonZeroBands = GraphicEqDefaults.toEqBands(gains, includeZeroBands = false)
        assertEquals(1, nonZeroBands.size)
        assertEquals(1000.0, nonZeroBands.first().fc, 1e-6)
        assertEquals(6.0, nonZeroBands.first().gainDb, 1e-6)

        val magAt1k = EqResponseCalculator.computeMagnitudeDb(allBands, 1000.0, 48000.0)
        assertEquals(6.0, magAt1k, 0.1)

        val analysis = EqResponseCalculator.analyzePreamp(allBands, 48000.0)
        assertEquals(6.0, analysis.peakGainDb, 0.15)
        assertEquals(-6.5, analysis.autoPreampDb, 0.15)
    }

    @Test
    fun presets_areValidAndMatchExactOrTolerance() {
        assertTrue(GraphicEqPresets.BUILT_IN.size >= 8)
        GraphicEqPresets.BUILT_IN.forEach { preset ->
            assertEquals(10, preset.gainsDb.size)
            assertTrue(preset.gainsDb.all { it in GraphicEqDefaults.MIN_GAIN_DB..GraphicEqDefaults.MAX_GAIN_DB })
            val matched = GraphicEqPresets.matchPreset(preset.gainsDb)
            assertNotNull("Preset ${preset.id} should match itself", matched)
            assertEquals(preset.id, matched!!.id)
        }

        val custom = listOf(1.5, 0.0, -2.5, 4.0, 0.0, 0.0, 3.0, 0.0, 0.0, 1.0)
        assertNull(GraphicEqPresets.matchPreset(custom))
        assertTrue(GraphicEqDefaults.hasAnyBoostOrCut(custom))
        assertFalse(GraphicEqDefaults.hasAnyBoostOrCut(GraphicEqDefaults.FLAT_GAINS))
    }

    @Test
    fun eqPrefs_defaultsToGraphicForFreshInstallAndParametricWhenManualBandsExist() {
        // Fresh prefs -> GRAPHIC by default
        assertEquals(ManualEqStyle.GRAPHIC, EqPrefs.getManualEqStyle())
        assertEquals(GraphicEqDefaults.FLAT_GAINS, EqPrefs.getGraphicEqGainsDb())

        // Legacy user who already has manual PEQ bands but never stored manualEqStyle -> PARAMETRIC
        EqPrefs.setManualBands(listOf(EqBand(FilterType.PEAK, 1000.0, 2.0, 1.41, true)))
        assertEquals(ManualEqStyle.PARAMETRIC, EqPrefs.getManualEqStyle())

        // Explicit choice persists
        EqPrefs.setManualEqStyle(ManualEqStyle.GRAPHIC)
        val pop = GraphicEqPresets.BUILT_IN.first { it.id == "pop" }
        EqPrefs.setGraphicEqGainsDb(pop.gainsDb)
        assertEquals(ManualEqStyle.GRAPHIC, EqPrefs.getManualEqStyle())
        assertEquals(pop.gainsDb, EqPrefs.getGraphicEqGainsDb())
    }
}
