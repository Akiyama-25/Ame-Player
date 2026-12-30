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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OpraParserAndRepositoryTest {

    private val sampleOpraJsonl = """
        {"type":"vendor","id":"sennheiser","data":{"name":"Sennheiser"}}
        {"type":"product","id":"sennheiser::hd_650","data":{"name":"HD 650","type":"headphones","subtype":"over_the_ear","vendor_id":"sennheiser"}}
        {"type":"eq","id":"sennheiser:hd_650::oratory1990_harman","data":{"author":"oratory1990","details":"Harman Target • leather earpads","type":"parametric_eq","parameters":{"gain_db":-6.5,"bands":[{"type":"low_shelf","frequency":105,"gain_db":5.5,"q":0.71},{"type":"peak_dip","frequency":1400,"gain_db":-1.2,"q":2.0},{"type":"high_shelf","frequency":10000,"gain_db":2.0,"slope":0.9},{"type":"low_pass","frequency":19000,"slope":12}]},"product_id":"sennheiser::hd_650"}}
        {"type":"vendor","id":"moondrop","data":{"name":"Moondrop"}}
        {"type":"product","id":"moondrop::aria","data":{"name":"Aria","type":"headphones","subtype":"in_ear","vendor_id":"moondrop"}}
        {"type":"eq","id":"moondrop:aria::autoeq_super_review","data":{"author":"AutoEQ","details":"Measured by Super Review","type":"parametric_eq","parameters":{"gain_db":-3.2,"bands":[{"type":"LS","frequency":105,"gain_db":-2.0,"q":0.7},{"type":"PK","frequency":3000,"gain_db":3.2,"q":4.0},{"type":"HS","frequency":10000,"gain_db":-1.5,"q":0.7}]},"product_id":"moondrop::aria"}}
    """.trimIndent()

    @Before
    fun setUp() {
        EqPrefs.resetForTesting()
    }

    @After
    fun tearDown() {
        EqPrefs.resetForTesting()
    }

    @Test
    fun parsesRealOpraJsonlWithSlopeConversionAndAttribution() {
        val presets = OpraParser.parseDatabaseJsonl(sampleOpraJsonl)
        assertEquals(2, presets.size)

        val aria = presets.first { it.id.contains("aria") }
        assertEquals("Moondrop", aria.vendor)
        assertEquals("Aria", aria.model)
        assertEquals("Moondrop Aria", aria.displayName)
        assertEquals(HeadphoneFormFactor.IN_EAR, aria.formFactor)
        assertEquals("AutoEQ", aria.author)
        assertEquals("Measured by Super Review", aria.targetCurve)
        assertEquals("OPRA", aria.source)
        assertEquals("CC BY-SA 4.0", aria.license)
        assertEquals(3, aria.bands.size)
        assertEquals(FilterType.LOW_SHELF, aria.bands[0].type)
        assertEquals(FilterType.PEAK, aria.bands[1].type)
        assertEquals(FilterType.HIGH_SHELF, aria.bands[2].type)

        val hd650 = presets.first { it.id.contains("hd_650") }
        assertEquals("Sennheiser", hd650.vendor)
        assertEquals("HD 650", hd650.model)
        assertEquals(HeadphoneFormFactor.OVER_EAR, hd650.formFactor)
        assertEquals("oratory1990", hd650.author)
        assertEquals("Harman Target", hd650.targetCurve)
        assertEquals(-6.5, hd650.originalPreampDb, 1e-6)
        // low_pass must be skipped, leaving 3 supported bands
        assertEquals(3, hd650.bands.size)
        assertTrue(hd650.bands[2].q > 0.1 && hd650.bands[2].q < 2.0)
    }

    @Test
    fun parsesAllFormFactorAliases() {
        assertEquals(HeadphoneFormFactor.OVER_EAR, OpraParser.parseFormFactor("over_the_ear"))
        assertEquals(HeadphoneFormFactor.OVER_EAR, OpraParser.parseFormFactor("over_ear"))
        assertEquals(HeadphoneFormFactor.ON_EAR, OpraParser.parseFormFactor("on_ear"))
        assertEquals(HeadphoneFormFactor.IN_EAR, OpraParser.parseFormFactor("in_ear"))
        assertEquals(HeadphoneFormFactor.EARBUD, OpraParser.parseFormFactor("earbuds"))
        assertEquals(HeadphoneFormFactor.UNKNOWN, OpraParser.parseFormFactor("something_else"))
    }

    @Test
    fun repositoryFetchesOnlineAndCachesOnlyInMemory() = runBlocking {
        var requestCount = 0
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestCount++
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sampleOpraJsonl.toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()

        val repo = OpraRepository(
            client = fakeClient,
            primaryUrl = "https://example.invalid/opra/database_v1.jsonl",
            fallbackUrl = null
        )

        val first = repo.fetchOnlineCatalog()
        assertTrue(first.isSuccess)
        assertEquals(2, first.getOrThrow().size)
        assertEquals(1, requestCount)

        // Second call uses in-memory session cache without hitting network
        val second = repo.fetchOnlineCatalog(forceRefresh = false)
        assertTrue(second.isSuccess)
        assertEquals(1, requestCount)

        // Force refresh re-fetches
        val refreshed = repo.fetchOnlineCatalog(forceRefresh = true)
        assertTrue(refreshed.isSuccess)
        assertEquals(2, requestCount)

        // Fetching catalog MUST NOT persist anything into EqPrefs active cache
        assertFalse(EqPrefs.hasAnyActiveOpraCacheEntry())

        repo.clearInMemoryCatalog()
        assertTrue(repo.getCachedCatalogInMemory().isEmpty())
    }

    @Test
    fun repositoryFallsBackToSecondaryUrlOnPrimaryFailure() = runBlocking {
        val requestedUrls = mutableListOf<String>()
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                requestedUrls += url
                if (url.contains("primary")) {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(503)
                        .message("Service Unavailable")
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(sampleOpraJsonl.toResponseBody("text/plain".toMediaType()))
                        .build()
                }
            }
            .build()

        val repo = OpraRepository(
            client = fakeClient,
            primaryUrl = "https://example.invalid/primary.jsonl",
            fallbackUrl = "https://example.invalid/mirror.jsonl"
        )

        val result = repo.fetchOnlineCatalog()
        assertTrue(result.isSuccess)
        assertEquals(2, result.getOrThrow().size)
        assertEquals(2, requestedUrls.size)
        assertTrue(requestedUrls[1].contains("mirror"))
    }

    @Test
    fun eqPrefsActiveOpraCacheStoresOnlyActiveAndClearsWhenUnused() {
        val presets = OpraParser.parseDatabaseJsonl(sampleOpraJsonl)
        val hd650 = presets.first { it.id.contains("hd_650") }
        val aria = presets.first { it.id.contains("aria") }

        // Defaults: prefer USB hardware volume is off by default (smooth software volume)
        assertFalse(EqPrefs.getPreferUsbHardwareVolume())
        assertFalse(EqState().preferUsbHardwareVolume)
        assertTrue(EqPrefs.getRememberPerUsbDevice())
        assertFalse(EqPrefs.hasAnyActiveOpraCacheEntry())

        // Storing active OPRA preset(s)
        EqPrefs.setEqMode(EqMode.HEADPHONE_MATCH)
        EqPrefs.setActiveOpraHeadphoneA(hd650)
        EqPrefs.setActiveOpraHeadphoneB(aria)
        assertTrue(EqPrefs.hasAnyActiveOpraCacheEntry())
        assertNotNull(EqPrefs.getActiveOpraHeadphoneA())
        assertNotNull(EqPrefs.getActiveOpraHeadphoneB())
        assertEquals(hd650.id, EqPrefs.getActiveOpraHeadphoneA()!!.id)
        assertEquals(aria.id, EqPrefs.getActiveOpraHeadphoneB()!!.id)

        // Clearing active OPRA cache removes both entries completely
        EqPrefs.clearActiveOpraCache()
        assertFalse(EqPrefs.hasAnyActiveOpraCacheEntry())
        assertNull(EqPrefs.getActiveOpraHeadphoneA())
        assertNull(EqPrefs.getActiveOpraHeadphoneB())

        // Manual USB device profile sanitizes away OPRA presets
        EqPrefs.saveDeviceProfile(
            "1234:5678",
            UsbDeviceEqProfile(
                deviceKey = "1234:5678",
                mode = EqMode.MANUAL,
                eqEnabled = true,
                activeOpraHeadphoneA = hd650,
                activeOpraHeadphoneB = aria
            )
        )
        val saved = EqPrefs.getDeviceProfile("1234:5678")!!
        assertNull(saved.activeOpraHeadphoneA)
        assertNull(saved.activeOpraHeadphoneB)
    }

    @Test
    fun parserDeduplicatesIdsAndPreservesTransientDisplayNameAfterRoundTrip() {
        val dupJsonl = sampleOpraJsonl + "\n" + sampleOpraJsonl
        val presets = OpraParser.parseDatabaseJsonl(dupJsonl)
        assertEquals(2, presets.size)

        val hd650 = presets.first { it.id.contains("hd_650") }
        EqPrefs.setActiveOpraHeadphoneA(hd650)
        val restored = EqPrefs.getActiveOpraHeadphoneA()
        assertNotNull(restored)
        assertEquals("Sennheiser HD 650", restored!!.displayName)
        assertTrue(restored.searchIndex.contains("sennheiser hd 650"))
    }
}
