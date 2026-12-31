package Akari.NCM.player.core.eq

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.math.exp
import kotlin.math.ln

class SquiglinkAndAutoEqFitterTest {

    private val samplePhoneBookJson = """
        [
          {
            "name": "Moondrop",
            "phones": [
              {
                "name": "Starfield 3",
                "file": ["Moondrop Starfield 3", "Moondrop Starfield 3 shallow", "Moondrop Starfield 3 deep"],
                "suffix": ["", "(insert: shallow)", "(insert: deep)"]
              },
              {
                "name": "Moondrop Chu 2",
                "file": "Moondrop Chu 2"
              }
            ]
          }
        ]
    """.trimIndent()

    private val sampleRewTxtLeft = """
        * Measurement data measured by REW V5.40
        * Source: USB-C Adapter
        Freq(Hz)	SPL(dB)	Phase(deg)
        20.0	84.7	0.0
        50.0	85.2	0.0
        100.0	83.0	0.0
        200.0	82.6	0.0
        500.0	80.0	0.0
        1000.0	79.3	0.0
        2000.0	84.0	0.0
        3000.0	87.0	0.0
        5000.0	87.4	0.0
        8000.0	86.6	0.0
        10000.0	75.9	0.0
        15000.0	71.2	0.0
        20000.0	64.4	0.0
    """.trimIndent()

    private val sampleRewTxtRight = """
        * Measurement data measured by REW V5.40
        20.0	85.1	0.0
        50.0	85.4	0.0
        100.0	83.2	0.0
        200.0	82.4	0.0
        500.0	80.0	0.0
        1000.0	79.5	0.0
        2000.0	84.2	0.0
        3000.0	87.2	0.0
        5000.0	87.0	0.0
        8000.0	86.2	0.0
        10000.0	76.1	0.0
        15000.0	71.6	0.0
        20000.0	65.0	0.0
    """.trimIndent()

    private val testSite = SquigSiteConfig(
        id = "superreview_iem",
        name = "Super* Review",
        dataBaseUrl = "https://example.invalid/data",
        formFactor = HeadphoneFormFactor.IN_EAR,
        rig = SquigMeasurementRig.IEC_711
    )

    @Before
    fun setUp() {
        EqPrefs.resetForTesting()
    }

    @After
    fun tearDown() {
        EqPrefs.resetForTesting()
    }

    @Test
    fun parsesPhoneBookWithVariantArraysAndNoDuplicateVendorPrefix() {
        val presets = SquiglinkParser.parsePhoneBookJson(
            jsonText = samplePhoneBookJson,
            site = testSite,
            requestedTarget = SquigTargetCurve.AUTO
        )
        assertEquals(4, presets.size)

        val mainStarfield = presets[0]
        assertEquals("Moondrop", mainStarfield.vendor)
        assertEquals("Starfield 3", mainStarfield.model)
        assertEquals("Moondrop Starfield 3", mainStarfield.displayName)
        assertEquals("Super* Review", mainStarfield.author)
        assertEquals("Squig.link", mainStarfield.source)
        assertEquals(HeadphoneFormFactor.IN_EAR, mainStarfield.formFactor)
        assertTrue(mainStarfield.bands.isEmpty())
        assertEquals("Moondrop Starfield 3", mainStarfield.squigMeasurement?.fileStem)

        val shallowStarfield = presets[1]
        assertEquals("Starfield 3 (insert: shallow)", shallowStarfield.model)
        assertEquals("Moondrop Starfield 3 (insert: shallow)", shallowStarfield.displayName)

        // Vendor prefix already present in model name should not duplicate "Moondrop Moondrop Chu 2"
        val chu2 = presets[3]
        assertEquals("Moondrop Chu 2", chu2.displayName)
    }

    @Test
    fun parsesMeasurementTxtAndAveragesStereoChannels() {
        val left = SquiglinkParser.parseMeasurementTxt(sampleRewTxtLeft)
        val right = SquiglinkParser.parseMeasurementTxt(sampleRewTxtRight)
        assertEquals(13, left.size)
        assertEquals(13, right.size)

        val avg = SquiglinkParser.averageStereoCurves(left, right)
        assertEquals(240, avg.size)
        assertEquals(84.9, SquiglinkParser.interpolateDb(avg, 20.0), 0.05)
        assertEquals(80.0, SquiglinkParser.interpolateDb(avg, 500.0), 0.05)
    }

    @Test
    fun biquadFitterReducesRmseSignificantlyOnStarfield3LikeResponse() {
        val left = SquiglinkParser.parseMeasurementTxt(sampleRewTxtLeft)
        val right = SquiglinkParser.parseMeasurementTxt(sampleRewTxtRight)
        val avg = SquiglinkParser.averageStereoCurves(left, right)

        val fit = AutoEqBiquadFitter.fitToTarget(
            measuredCurve = avg,
            targetCurve = SquigTargetCurve.HARMAN_IE_2019,
            sampleRate = 48000.0
        )

        assertTrue("Expected non-empty fitted bands", fit.bands.isNotEmpty())
        assertTrue("Expected at most 10 fitted bands", fit.bands.size <= 10)
        assertTrue(
            "Expected substantial RMSE reduction: before=${fit.rmseBeforeDb}, after=${fit.rmseAfterDb}",
            fit.rmseAfterDb < fit.rmseBeforeDb * 0.45 && fit.rmseAfterDb < 1.0
        )
        // Bands should be sorted by frequency ascending and have sane Q / gain bounds
        for (i in 1 until fit.bands.size) {
            assertTrue(fit.bands[i].fc >= fit.bands[i - 1].fc)
        }
        fit.bands.forEach { band ->
            assertTrue("fc out of range: ${band.fc}", band.fc in 20.0..15000.0)
            assertTrue("Q out of range: ${band.q}", band.q in 0.4..8.0)
            assertTrue("gain out of range: ${band.gainDb}", band.gainDb in -12.0..10.0)
        }
        // Positive boosts must trigger safe negative auto-preamp
        if (fit.preampAnalysis.peakGainDb > 0.1) {
            assertTrue(fit.preampAnalysis.autoPreampDb < 0.0)
        }
    }

    @Test
    fun biquadFitterProducesNearZeroErrorWhenAlreadyMatchingTarget() {
        val lnMin = ln(20.0)
        val lnMax = ln(20000.0)
        val exactCurve = List(128) { i ->
            val f = exp(lnMin + (i.toDouble() / 127.0) * (lnMax - lnMin))
            val db = 80.0 + SquiglinkTargets.evaluateDb(SquigTargetCurve.HARMAN_IE_2019, f)
            EqResponseCalculator.FrequencyPoint(f, db)
        }

        val fit = AutoEqBiquadFitter.fitToTarget(
            measuredCurve = exactCurve,
            targetCurve = SquigTargetCurve.HARMAN_IE_2019
        )
        assertTrue("Expected baseline RMSE near 0, got ${fit.rmseBeforeDb}", fit.rmseBeforeDb < 0.15)
        assertTrue("Expected fitted RMSE near 0, got ${fit.rmseAfterDb}", fit.rmseAfterDb < 0.2)
    }

    @Test
    fun targetResolutionMatchesRigAndFormFactorAutomatically() {
        assertEquals(
            SquigTargetCurve.HARMAN_IE_2019,
            SquiglinkTargets.resolveEffectiveTarget(
                SquigTargetCurve.AUTO,
                SquigMeasurementRig.IEC_711,
                HeadphoneFormFactor.IN_EAR
            )
        )
        assertEquals(
            SquigTargetCurve.JM1_5128,
            SquiglinkTargets.resolveEffectiveTarget(
                SquigTargetCurve.AUTO,
                SquigMeasurementRig.BK_5128,
                HeadphoneFormFactor.IN_EAR
            )
        )
        assertEquals(
            SquigTargetCurve.HARMAN_OE_2018,
            SquiglinkTargets.resolveEffectiveTarget(
                SquigTargetCurve.AUTO,
                SquigMeasurementRig.OVER_EAR_GRAS,
                HeadphoneFormFactor.OVER_EAR
            )
        )
        assertEquals(
            SquigTargetCurve.ORATORY_IE,
            SquiglinkTargets.resolveEffectiveTarget(
                SquigTargetCurve.ORATORY_IE,
                SquigMeasurementRig.IEC_711,
                HeadphoneFormFactor.IN_EAR
            )
        )
    }

    @Test
    fun repositoryFetchesMultiSiteToleratingFailuresAndCachesRawCurvesForRefit() = runBlocking {
        val requestedUrls = mutableListOf<String>()
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                requestedUrls += url
                when {
                    url.contains("broken.invalid") -> Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(503)
                        .message("Unavailable")
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                    url.endsWith("phone_book.json") -> Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(samplePhoneBookJson.toResponseBody("application/json".toMediaType()))
                        .build()
                    url.endsWith("L.txt") -> Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(sampleRewTxtLeft.toResponseBody("text/plain".toMediaType()))
                        .build()
                    url.endsWith("R.txt") -> Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(sampleRewTxtRight.toResponseBody("text/plain".toMediaType()))
                        .build()
                    else -> Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                }
            }
            .build()

        val brokenSite = SquigSiteConfig(
            id = "broken",
            name = "Broken Site",
            dataBaseUrl = "https://broken.invalid/data",
            formFactor = HeadphoneFormFactor.IN_EAR,
            rig = SquigMeasurementRig.IEC_711
        )
        val repo = SquiglinkRepository(
            client = fakeClient,
            sites = listOf(brokenSite, testSite)
        )

        val catalogResult = repo.fetchOnlineCatalog()
        assertTrue(catalogResult.isSuccess)
        val catalog = catalogResult.getOrThrow()
        assertEquals(4, catalog.size)
        assertFalse(EqPrefs.hasAnyActiveOpraCacheEntry())

        val starfield3 = catalog.first { it.displayName == "Moondrop Starfield 3" }
        val fittedHarman = repo.resolveAndFitPreset(starfield3, SquigTargetCurve.HARMAN_IE_2019)
        assertTrue(fittedHarman.isSuccess)
        val presetHarman = fittedHarman.getOrThrow()
        assertTrue(presetHarman.bands.isNotEmpty())
        assertTrue(presetHarman.targetCurve.contains("Harman IE 2019"))

        val requestCountAfterFirstFit = requestedUrls.size

        // Re-fitting same headphone to oratory1990 IE must reuse cached raw FR curve (0 new HTTP calls)
        val fittedOratory = repo.resolveAndFitPreset(starfield3, SquigTargetCurve.ORATORY_IE)
        assertTrue(fittedOratory.isSuccess)
        assertEquals(requestCountAfterFirstFit, requestedUrls.size)
        assertTrue(fittedOratory.getOrThrow().targetCurve.contains("oratory1990 In-Ear"))
    }

    @Test
    fun eqPrefsDefaultsToSquiglinkAndAutoTargetAndPersistsChanges() {
        assertEquals(EqCatalogSource.SQUIGLINK, EqPrefs.getCatalogSource())
        assertEquals(SquigTargetCurve.AUTO, EqPrefs.getSquigTargetCurve())

        EqPrefs.setCatalogSource(EqCatalogSource.OPRA)
        EqPrefs.setSquigTargetCurve(SquigTargetCurve.ORATORY_IE)
        assertEquals(EqCatalogSource.OPRA, EqPrefs.getCatalogSource())
        assertEquals(SquigTargetCurve.ORATORY_IE, EqPrefs.getSquigTargetCurve())
    }
}
