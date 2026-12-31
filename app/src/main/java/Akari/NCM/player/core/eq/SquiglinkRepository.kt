package Akari.NCM.player.core.eq

import Akari.NCM.player.core.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Collections
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Fetches multi-site Squig.link `phone_book.json` catalogs ONLINE ONLY (in memory) and
 * downloads individual headphone L/R frequency response `.txt` files on demand to fit
 * parametric EQ bands locally via [AutoEqBiquadFitter].
 */
class SquiglinkRepository(
    private val client: OkHttpClient = defaultHttpClient(),
    private val sites: List<SquigSiteConfig> = DEFAULT_SITES
) {
    private val catalogMutex = Mutex()
    private val fetchSemaphore = Semaphore(MAX_CONCURRENT_REQUESTS)

    @Volatile
    private var inMemoryCatalog: List<OpraHeadphonePreset>? = null

    private val rawCurveCache: MutableMap<String, List<EqResponseCalculator.FrequencyPoint>> =
        Collections.synchronizedMap(
            object : LinkedHashMap<String, List<EqResponseCalculator.FrequencyPoint>>(32, 0.75f, true) {
                override fun removeEldestEntry(
                    eldest: MutableMap.MutableEntry<String, List<EqResponseCalculator.FrequencyPoint>>?
                ): Boolean = size > MAX_CACHED_RAW_CURVES
            }
        )

    suspend fun fetchOnlineCatalog(
        forceRefresh: Boolean = false,
        targetCurve: SquigTargetCurve = SquigTargetCurve.AUTO
    ): Result<List<OpraHeadphonePreset>> {
        if (!forceRefresh) {
            inMemoryCatalog?.let { cached ->
                return Result.success(relabelCatalogTarget(cached, targetCurve))
            }
        }
        return catalogMutex.withLock {
            if (!forceRefresh) {
                inMemoryCatalog?.let { cached ->
                    return@withLock Result.success(relabelCatalogTarget(cached, targetCurve))
                }
            }
            withContext(Dispatchers.IO) {
                val startMs = System.currentTimeMillis()
                AppLogger.i(TAG, "Fetching Squig.link catalogs from ${sites.size} sites (forceRefresh=$forceRefresh)")

                val perSiteResults = coroutineScope {
                    sites.map { site ->
                        async {
                            fetchSemaphore.withPermit {
                                runCatching {
                                    val url = "${site.dataBaseUrl.trimEnd('/')}/phone_book.json"
                                    val body = downloadText(url)
                                    SquiglinkParser.parsePhoneBookJson(
                                        jsonText = body,
                                        site = site,
                                        requestedTarget = targetCurve
                                    )
                                }.onFailure { err ->
                                    AppLogger.w(TAG, "Squig.link site '${site.name}' failed: ${err.message}")
                                }.getOrNull()
                            }
                        }
                    }.awaitAll()
                }

                val merged = ArrayList<OpraHeadphonePreset>(8192)
                var succeededSites = 0
                for (siteItems in perSiteResults) {
                    if (!siteItems.isNullOrEmpty()) {
                        succeededSites++
                        merged.addAll(siteItems)
                    }
                }

                val costMs = System.currentTimeMillis() - startMs
                if (merged.isEmpty()) {
                    val err = IOException("无法连接任何 Squig.link 数据库站点")
                    AppLogger.e(TAG, "All ${sites.size} Squig.link sites failed (${costMs}ms)")
                    return@withContext Result.failure(err)
                }

                inMemoryCatalog = merged
                AppLogger.i(
                    TAG,
                    "Loaded ${merged.size} Squig.link measurements from $succeededSites/${sites.size} sites in ${costMs}ms"
                )
                Result.success(merged)
            }
        }
    }

    /**
     * Fetches the L/R raw frequency response `.txt` measurement for [preset] (or reuses the
     * in-memory curve cache) and fits a 10-band parametric EQ toward [targetCurve].
     */
    suspend fun resolveAndFitPreset(
        preset: OpraHeadphonePreset,
        targetCurve: SquigTargetCurve = SquigTargetCurve.AUTO,
        sampleRate: Double = 48000.0
    ): Result<OpraHeadphonePreset> {
        val ref = preset.squigMeasurement ?: return Result.success(preset)
        return runCatching {
            val curve = rawCurveCache[preset.id] ?: withContext(Dispatchers.IO) {
                val downloaded = downloadMeasurementCurve(ref)
                if (downloaded.isEmpty()) {
                    throw IOException("无法下载 ${preset.displayName} (${ref.siteName}) 的频响曲线数据")
                }
                rawCurveCache[preset.id] = downloaded
                downloaded
            }

            val effectiveTarget = SquiglinkTargets.resolveEffectiveTarget(
                requested = targetCurve,
                rig = ref.rig,
                formFactor = preset.formFactor
            )

            val fitStartMs = System.currentTimeMillis()
            val fitResult = withContext(Dispatchers.Default) {
                AutoEqBiquadFitter.fitToTarget(
                    measuredCurve = curve,
                    targetCurve = effectiveTarget,
                    sampleRate = sampleRate
                )
            }
            val fitCostMs = System.currentTimeMillis() - fitStartMs

            val effectiveBands = if (fitResult.bands.isNotEmpty()) {
                fitResult.bands
            } else {
                listOf(EqBand(type = FilterType.PEAK, fc = 1000.0, gainDb = 0.0, q = 1.0, enabled = false))
            }

            AppLogger.i(
                TAG,
                "Fitted Squig.link '${preset.displayName}' (${ref.siteName}) -> ${effectiveTarget.displayName}: " +
                    "${effectiveBands.size} bands, RMSE ${String.format(Locale.US, "%.2f", fitResult.rmseBeforeDb)} -> " +
                    "${String.format(Locale.US, "%.2f", fitResult.rmseAfterDb)} dB in ${fitCostMs}ms"
            )

            preset.copy(
                targetCurve = "${effectiveTarget.displayName} (${ref.rig.shortLabel})",
                source = SquiglinkParser.SQUIGLINK_SOURCE,
                bands = effectiveBands,
                originalPreampDb = fitResult.preampAnalysis.autoPreampDb,
                license = SquiglinkParser.SQUIGLINK_LICENSE
            )
        }
    }

    fun relabelCatalogTarget(
        catalog: List<OpraHeadphonePreset>,
        targetCurve: SquigTargetCurve
    ): List<OpraHeadphonePreset> {
        return catalog.map { item ->
            val ref = item.squigMeasurement ?: return@map item
            val effectiveTarget = SquiglinkTargets.resolveEffectiveTarget(
                requested = targetCurve,
                rig = ref.rig,
                formFactor = item.formFactor
            )
            val nextLabel = "${effectiveTarget.displayName} (${ref.rig.shortLabel})"
            if (item.targetCurve == nextLabel) item else item.copy(targetCurve = nextLabel)
        }
    }

    fun clearInMemoryCache() {
        inMemoryCatalog = null
        rawCurveCache.clear()
    }

    private suspend fun downloadMeasurementCurve(
        ref: SquigMeasurementRef
    ): List<EqResponseCalculator.FrequencyPoint> = coroutineScope {
        val styleOrder = when (ref.preferredChannelStyle) {
            SquigChannelFileStyle.LR_PLAIN -> listOf(
                SquigChannelFileStyle.LR_PLAIN,
                SquigChannelFileStyle.LR_NUMBERED,
                SquigChannelFileStyle.SINGLE_TXT
            )
            SquigChannelFileStyle.LR_NUMBERED -> listOf(
                SquigChannelFileStyle.LR_NUMBERED,
                SquigChannelFileStyle.LR_PLAIN,
                SquigChannelFileStyle.SINGLE_TXT
            )
            SquigChannelFileStyle.SINGLE_TXT -> listOf(
                SquigChannelFileStyle.SINGLE_TXT,
                SquigChannelFileStyle.LR_PLAIN,
                SquigChannelFileStyle.LR_NUMBERED
            )
        }

        for (style in styleOrder) {
            when (style) {
                SquigChannelFileStyle.LR_PLAIN -> {
                    val leftDef = async { fetchCurveOrNull(buildFileUrl(ref.dataBaseUrl, "${ref.fileStem} L.txt")) }
                    val rightDef = async { fetchCurveOrNull(buildFileUrl(ref.dataBaseUrl, "${ref.fileStem} R.txt")) }
                    val avg = SquiglinkParser.averageStereoCurves(leftDef.await(), rightDef.await())
                    if (avg.isNotEmpty()) return@coroutineScope avg
                }
                SquigChannelFileStyle.LR_NUMBERED -> {
                    val leftDef = async { fetchCurveOrNull(buildFileUrl(ref.dataBaseUrl, "${ref.fileStem} L1.txt")) }
                    val rightDef = async { fetchCurveOrNull(buildFileUrl(ref.dataBaseUrl, "${ref.fileStem} R1.txt")) }
                    val avg = SquiglinkParser.averageStereoCurves(leftDef.await(), rightDef.await())
                    if (avg.isNotEmpty()) return@coroutineScope avg
                }
                SquigChannelFileStyle.SINGLE_TXT -> {
                    val single = fetchCurveOrNull(buildFileUrl(ref.dataBaseUrl, "${ref.fileStem}.txt"))
                    if (!single.isNullOrEmpty()) return@coroutineScope single
                }
            }
        }
        emptyList()
    }

    private fun fetchCurveOrNull(url: String?): List<EqResponseCalculator.FrequencyPoint>? {
        if (url == null) return null
        return runCatching {
            val text = downloadText(url)
            SquiglinkParser.parseMeasurementTxt(text).takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private fun downloadText(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} for $url")
            }
            val body = response.body ?: throw IOException("Empty response from $url")
            return body.string()
        }
    }

    companion object {
        private const val TAG = "AME_SQUIG"
        private const val MAX_CONCURRENT_REQUESTS = 6
        private const val MAX_CACHED_RAW_CURVES = 64
        private const val USER_AGENT = "AmePlayer/1.0 (AutoEQ Squiglink)"

        internal fun buildFileUrl(dataBaseUrl: String, fileName: String): String? {
            val base = dataBaseUrl.trimEnd('/').toHttpUrlOrNull() ?: return null
            val builder = base.newBuilder()
            fileName.split('/').filter { it.isNotEmpty() }.forEach { segment ->
                builder.addPathSegment(segment)
            }
            return builder.build().toString()
        }

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()

        /**
         * Curated, verified fast & open Squig.link reviewer databases covering 7,500+ modern IEMs,
         * over-ear headphones, and B&K 5128 measurements.
         */
        val DEFAULT_SITES: List<SquigSiteConfig> = listOf(
            // Major multi-category & fast-updating IEM reviewers
            SquigSiteConfig(
                id = "superreview_iem",
                name = "Super* Review",
                dataBaseUrl = "https://squig.link/data",
                formFactor = HeadphoneFormFactor.IN_EAR,
                rig = SquigMeasurementRig.IEC_711,
                preferredChannelStyle = SquigChannelFileStyle.LR_PLAIN
            ),
            SquigSiteConfig(
                id = "aftersound_iem",
                name = "Aftersound",
                dataBaseUrl = "https://aftersound.squig.link/data",
                formFactor = HeadphoneFormFactor.IN_EAR,
                rig = SquigMeasurementRig.IEC_711,
                preferredChannelStyle = SquigChannelFileStyle.LR_PLAIN
            ),
            SquigSiteConfig(
                id = "audioamigo_iem",
                name = "Audio Amigo",
                dataBaseUrl = "https://audioamigo.squig.link/data",
                formFactor = HeadphoneFormFactor.IN_EAR,
                rig = SquigMeasurementRig.IEC_711,
                preferredChannelStyle = SquigChannelFileStyle.LR_PLAIN
            ),
            SquigSiteConfig(
                id = "jaytiss_iem",
                name = "Jaytiss",
                dataBaseUrl = "https://jaytiss.squig.link/data",
                formFactor = HeadphoneFormFactor.IN_EAR,
                rig = SquigMeasurementRig.IEC_711,
                preferredChannelStyle = SquigChannelFileStyle.LR_PLAIN
            ),
            SquigSiteConfig(
                id = "hbb_iem",
                name = "Hawaii Bad Boy",
                dataBaseUrl = "https://hbb.squig.link/data",
                formFactor = HeadphoneFormFactor.IN_EAR,
                rig = SquigMeasurementRig.IEC_711,
                preferredChannelStyle = SquigChannelFileStyle.LR_PLAIN
            ),
            SquigSiteConfig(
                id = "timmyv_iem",
                name = "TimTuned",
                dataBaseUrl = "https://timmyv.squig.link/data",
                formFactor = HeadphoneFormFactor.IN_EAR,
                rig = SquigMeasurementRig.IEC_711,
                preferredChannelStyle = SquigChannelFileStyle.LR_PLAIN
            ),
            SquigSiteConfig(
                id = "practiphile_iem",
                name = "Practiphile",
                dataBaseUrl = "https://practiphile.squig.link/data",
                formFactor = HeadphoneFormFactor.IN_EAR,
                rig = SquigMeasurementRig.IEC_711,
                preferredChannelStyle = SquigChannelFileStyle.LR_PLAIN
            ),
            SquigSiteConfig(
                id = "atechreviews_iem",
                name = "ATechReviews",
                dataBaseUrl = "https://atechreviews.squig.link/data",
                formFactor = HeadphoneFormFactor.IN_EAR,
                rig = SquigMeasurementRig.IEC_711,
                preferredChannelStyle = SquigChannelFileStyle.LR_PLAIN
            ),
            SquigSiteConfig(
                id = "precogvision_iem",
                name = "Precogvision",
                dataBaseUrl = "https://precog.squig.link/data",
                formFactor = HeadphoneFormFactor.IN_EAR,
                rig = SquigMeasurementRig.IEC_711,
                preferredChannelStyle = SquigChannelFileStyle.LR_PLAIN
            ),
            SquigSiteConfig(
                id = "pw_iem",
                name = "Paul Wasabii",
                dataBaseUrl = "https://pw.squig.link/data",
                formFactor = HeadphoneFormFactor.IN_EAR,
                rig = SquigMeasurementRig.IEC_711,
                preferredChannelStyle = SquigChannelFileStyle.LR_PLAIN
            ),
            SquigSiteConfig(
                id = "tonedeafmonk_iem",
                name = "ToneDeafMonk",
                dataBaseUrl = "https://tonedeafmonk.squig.link/data",
                formFactor = HeadphoneFormFactor.IN_EAR,
                rig = SquigMeasurementRig.IEC_711,
                preferredChannelStyle = SquigChannelFileStyle.LR_PLAIN
            ),
            SquigSiteConfig(
                id = "ianfann_iem",
                name = "Ian Fann",
                dataBaseUrl = "https://ianfann.squig.link/data",
                formFactor = HeadphoneFormFactor.IN_EAR,
                rig = SquigMeasurementRig.IEC_711,
                preferredChannelStyle = SquigChannelFileStyle.LR_PLAIN
            ),
            SquigSiteConfig(
                id = "gadgetrytech_iem",
                name = "Gadgetry Tech",
                dataBaseUrl = "https://gadgetrytech.squig.link/data",
                formFactor = HeadphoneFormFactor.IN_EAR,
                rig = SquigMeasurementRig.IEC_711,
                preferredChannelStyle = SquigChannelFileStyle.LR_PLAIN
            ),
            // B&K 5128 & listener databases
            SquigSiteConfig(
                id = "listener_5128",
                name = "listener (5128)",
                dataBaseUrl = "https://listener.squig.link/5128/data",
                formFactor = HeadphoneFormFactor.IN_EAR,
                rig = SquigMeasurementRig.BK_5128,
                preferredChannelStyle = SquigChannelFileStyle.LR_NUMBERED
            ),
            SquigSiteConfig(
                id = "listener_iem",
                name = "listener",
                dataBaseUrl = "https://listener.squig.link/iems/data",
                formFactor = HeadphoneFormFactor.IN_EAR,
                rig = SquigMeasurementRig.IEC_711,
                preferredChannelStyle = SquigChannelFileStyle.LR_NUMBERED
            ),
            // Over-ear headphone databases
            SquigSiteConfig(
                id = "gadgetrytech_hp",
                name = "Gadgetry Tech",
                dataBaseUrl = "https://gadgetrytech.squig.link/headsets/data",
                formFactor = HeadphoneFormFactor.OVER_EAR,
                rig = SquigMeasurementRig.OVER_EAR_GRAS,
                preferredChannelStyle = SquigChannelFileStyle.LR_PLAIN
            ),
            SquigSiteConfig(
                id = "superreview_hp",
                name = "Super* Review",
                dataBaseUrl = "https://squig.link/headphones/data",
                formFactor = HeadphoneFormFactor.OVER_EAR,
                rig = SquigMeasurementRig.OVER_EAR_GRAS,
                preferredChannelStyle = SquigChannelFileStyle.LR_NUMBERED
            ),
            SquigSiteConfig(
                id = "audioamigo_hp",
                name = "Audio Amigo",
                dataBaseUrl = "https://audioamigo.squig.link/headphones/data",
                formFactor = HeadphoneFormFactor.OVER_EAR,
                rig = SquigMeasurementRig.OVER_EAR_GRAS,
                preferredChannelStyle = SquigChannelFileStyle.LR_PLAIN
            ),
            SquigSiteConfig(
                id = "listener_hp",
                name = "listener",
                dataBaseUrl = "https://listener.squig.link/data",
                formFactor = HeadphoneFormFactor.OVER_EAR,
                rig = SquigMeasurementRig.OVER_EAR_GRAS,
                preferredChannelStyle = SquigChannelFileStyle.LR_NUMBERED
            )
        )
    }
}
