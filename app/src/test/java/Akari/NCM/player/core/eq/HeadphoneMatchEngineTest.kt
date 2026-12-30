package Akari.NCM.player.core.eq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadphoneMatchEngineTest {

    private fun preset(
        id: String,
        vendor: String,
        model: String,
        formFactor: HeadphoneFormFactor = HeadphoneFormFactor.OVER_EAR,
        author: String = "oratory1990",
        targetCurve: String = "Harman Target",
        bands: List<EqBand> = listOf(EqBand(FilterType.PEAK, fc = 1000.0, gainDb = 3.0, q = 1.4)),
        originalPreampDb: Double = -9.9
    ) = OpraHeadphonePreset(
        id = id,
        vendor = vendor,
        model = model,
        formFactor = formFactor,
        author = author,
        targetCurve = targetCurve,
        bands = bands,
        originalPreampDb = originalPreampDb
    )

    @Test
    fun buildCorrectionDiscardsOriginalPreampAndRecomputes() {
        val a = preset(
            id = "a",
            vendor = "Sennheiser",
            model = "HD 650",
            bands = listOf(EqBand(FilterType.PEAK, fc = 200.0, gainDb = -3.0, q = 1.0)),
            originalPreampDb = -6.0
        )
        val result = HeadphoneMatchEngine.buildCorrection(a)
        assertEquals(MatchCompatibility.EXACT, result.compatibility)
        assertEquals(0.0, result.autoPreampDb, 1e-4)
        assertEquals(a.bands, result.bands)
    }

    @Test
    fun buildMatchExactSamePresetYieldsFlatResponse() {
        val a = preset(
            id = "hd650",
            vendor = "Sennheiser",
            model = "HD 650",
            bands = listOf(
                EqBand(FilterType.LOW_SHELF, fc = 105.0, gainDb = 5.5, q = 0.7),
                EqBand(FilterType.PEAK, fc = 3000.0, gainDb = -2.5, q = 2.0)
            ),
            originalPreampDb = -5.5
        )
        val result = HeadphoneMatchEngine.buildMatch(a, a.copy(id = "hd650_b"))
        assertEquals(MatchCompatibility.EXACT, result.compatibility)
        assertEquals(0.0, EqResponseCalculator.computeMagnitudeDb(result.bands, 50.0), 1e-5)
        assertEquals(0.0, EqResponseCalculator.computeMagnitudeDb(result.bands, 3000.0), 1e-5)
        assertEquals(0.0, result.autoPreampDb, 1e-4)
        // Always includes 10 kHz+ disclaimer
        assertTrue(result.warnings.any { it.contains("10 kHz") })
    }

    @Test
    fun buildMatchFlagsCrossAuthorCrossTargetAndCrossFormFactor() {
        val overEar = preset(
            id = "a",
            vendor = "Sennheiser",
            model = "HD 600",
            formFactor = HeadphoneFormFactor.OVER_EAR,
            author = "oratory1990",
            targetCurve = "Harman Target",
            bands = listOf(EqBand(FilterType.PEAK, fc = 1000.0, gainDb = 4.0, q = 1.5))
        )
        val crossAuthor = preset(
            id = "b1",
            vendor = "Hifiman",
            model = "Sundara",
            formFactor = HeadphoneFormFactor.OVER_EAR,
            author = "AutoEQ",
            targetCurve = "Harman Target",
            bands = listOf(EqBand(FilterType.PEAK, fc = 1000.0, gainDb = -4.0, q = 1.5))
        )
        val resAuthor = HeadphoneMatchEngine.buildMatch(overEar, crossAuthor)
        assertEquals(MatchCompatibility.CROSS_AUTHOR, resAuthor.compatibility)
        assertTrue(resAuthor.warnings.any { it.contains("跨作者") })
        assertTrue("Expected high boost warning for +8dB combined peak", resAuthor.warnings.any { it.contains("+6.0 dB") })

        val crossTarget = crossAuthor.copy(targetCurve = "Measured by Innerfidelity")
        val resTarget = HeadphoneMatchEngine.buildMatch(overEar, crossTarget)
        assertEquals(MatchCompatibility.CROSS_TARGET, resTarget.compatibility)
        assertTrue(resTarget.warnings.any { it.contains("跨目标") })

        val inEar = crossTarget.copy(id = "b3", formFactor = HeadphoneFormFactor.IN_EAR)
        val resForm = HeadphoneMatchEngine.buildMatch(overEar, inEar)
        assertEquals(MatchCompatibility.CROSS_FORM_FACTOR, resForm.compatibility)
        assertTrue(resForm.warnings.any { it.contains("头戴式 vs 入耳") })
    }

    @Test
    fun filterCompatibleTargetsRespectsStrictToggleAndExcludesSelf() {
        val a = preset("a", "Sennheiser", "HD 650", author = "oratory1990", targetCurve = "Harman Target")
        val same = preset("b", "Sennheiser", "HD 600", author = "oratory1990", targetCurve = "Harman Target")
        val diffTarget = preset("c", "Focal", "Clear", author = "oratory1990", targetCurve = "Optimum HiFi")
        val diffAuthor = preset("d", "Sony", "WH-1000XM5", author = "AutoEQ", targetCurve = "Measured by Oratory1990")

        val catalog = listOf(a, same, diffTarget, diffAuthor)

        val strict = HeadphoneMatchEngine.filterCompatibleTargets(a, catalog, strictSameSourceAndTarget = true)
        assertEquals(listOf("b"), strict.map { it.id })

        val relaxed = HeadphoneMatchEngine.filterCompatibleTargets(a, catalog, strictSameSourceAndTarget = false)
        assertEquals(listOf("b", "c", "d"), relaxed.map { it.id })
    }
}
