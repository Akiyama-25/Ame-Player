package Akari.NCM.player.core.eq

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedReader
import java.util.Locale
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Parses the live OPRA `dist/database_v1.jsonl` format documented at
 * https://github.com/opra-project/OPRA/blob/main/docs/CONSUMING.md
 *
 * Each line is one of:
 * - `{"type":"vendor","id":"...","data":{"name":"..."}}`
 * - `{"type":"product","id":"...","data":{"name":"...","type":"headphones","subtype":"over_the_ear|on_ear|in_ear|earbuds","vendor_id":"..."}}`
 * - `{"type":"eq","id":"...","data":{"author":"...","details":"...","type":"parametric_eq","parameters":{"gain_db":...,"bands":[...]},"product_id":"..."}}`
 */
object OpraParser {

    const val OPRA_SOURCE = "OPRA"
    const val OPRA_LICENSE = "CC BY-SA 4.0"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Serializable
    private data class OpraJsonlEntry(
        val type: String? = null,
        val id: String? = null,
        val data: OpraEntryData? = null
    )

    @Serializable
    private data class OpraEntryData(
        val name: String? = null,
        @SerialName("vendor_id") val vendorId: String? = null,
        val subtype: String? = null,
        val type: String? = null,
        @SerialName("product_id") val productId: String? = null,
        val author: String? = null,
        val details: String? = null,
        val parameters: OpraParameters? = null
    )

    @Serializable
    private data class OpraParameters(
        @SerialName("gain_db") val gainDb: Double? = null,
        val bands: List<OpraBandEntry>? = null
    )

    @Serializable
    private data class OpraBandEntry(
        val type: String? = null,
        val frequency: Double? = null,
        val fc: Double? = null,
        @SerialName("gain_db") val gainDb: Double? = null,
        val gain: Double? = null,
        val q: Double? = null,
        val slope: Double? = null
    )

    private data class RawProduct(
        val id: String,
        val vendorId: String,
        val name: String,
        val formFactor: HeadphoneFormFactor
    )

    private data class RawEq(
        val id: String,
        val productId: String,
        val author: String,
        val details: String,
        val preampDb: Double,
        val bands: List<EqBand>
    )

    fun parseDatabaseJsonl(jsonl: String): List<OpraHeadphonePreset> {
        return jsonl.reader().buffered().use { parseDatabaseJsonl(it) }
    }

    fun parseDatabaseJsonl(reader: BufferedReader): List<OpraHeadphonePreset> {
        val vendors = HashMap<String, String>(1024)
        val products = HashMap<String, RawProduct>(8192)
        val eqs = ArrayList<RawEq>(16384)
        val seenEqIds = HashSet<String>(16384)

        reader.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            val entry = runCatching { json.decodeFromString(OpraJsonlEntry.serializer(), line) }.getOrNull()
                ?: return@forEach
            val entryType = entry.type ?: return@forEach
            val id = entry.id ?: return@forEach
            val data = entry.data ?: return@forEach

            when (entryType) {
                "vendor" -> {
                    val name = data.name?.trim().orEmpty()
                    if (name.isNotEmpty()) {
                        vendors[id] = name
                    }
                }

                "product" -> {
                    val name = data.name?.trim().orEmpty()
                    val vendorId = data.vendorId?.trim().orEmpty()
                    if (name.isNotEmpty()) {
                        products[id] = RawProduct(
                            id = id,
                            vendorId = vendorId,
                            name = name,
                            formFactor = parseFormFactor(data.subtype)
                        )
                    }
                }

                "eq" -> {
                    val eqType = data.type ?: "parametric_eq"
                    if (!eqType.equals("parametric_eq", ignoreCase = true)) return@forEach
                    if (!seenEqIds.add(id)) return@forEach
                    val productId = data.productId?.trim().orEmpty()
                    if (productId.isEmpty()) return@forEach
                    val params = data.parameters ?: return@forEach
                    val rawBands = params.bands ?: return@forEach
                    val bands = parseBandEntries(rawBands)
                    if (bands.isEmpty()) return@forEach
                    val author = data.author?.trim().orEmpty().ifEmpty { "Unknown" }
                    val details = data.details?.trim().orEmpty()
                    val preampDb = params.gainDb?.takeIf { it.isFinite() } ?: 0.0
                    eqs += RawEq(
                        id = id,
                        productId = productId,
                        author = author,
                        details = details,
                        preampDb = preampDb,
                        bands = bands
                    )
                }
            }
        }

        val presets = ArrayList<OpraHeadphonePreset>(eqs.size)
        for (eq in eqs) {
            val product = products[eq.productId] ?: continue
            val vendorName = vendors[product.vendorId]
                ?: prettifyVendorId(product.vendorId)
            val targetCurve = extractTargetCurve(eq.details, eq.author)
            presets += OpraHeadphonePreset(
                id = eq.id,
                vendor = vendorName,
                model = product.name,
                formFactor = product.formFactor,
                author = eq.author,
                targetCurve = targetCurve,
                source = OPRA_SOURCE,
                bands = eq.bands,
                originalPreampDb = eq.preampDb,
                license = OPRA_LICENSE
            )
        }

        presets.sortWith(
            compareBy<OpraHeadphonePreset>(
                { it.vendor.lowercase(Locale.ROOT) },
                { it.model.lowercase(Locale.ROOT) },
                { it.author.lowercase(Locale.ROOT) },
                { it.targetCurve.lowercase(Locale.ROOT) }
            )
        )
        return presets
    }

    private fun parseBandEntries(entries: List<OpraBandEntry>): List<EqBand> {
        val result = ArrayList<EqBand>(entries.size)
        for (entry in entries) {
            val filterType = parseFilterType(entry.type) ?: continue
            val fc = entry.frequency ?: entry.fc ?: continue
            if (!fc.isFinite() || fc <= 0.0) continue
            val gainDb = entry.gainDb ?: entry.gain ?: 0.0
            if (!gainDb.isFinite()) continue

            val rawQ = entry.q
            val rawSlope = entry.slope
            val q = when {
                rawQ != null && rawQ.isFinite() && rawQ > 0.01 -> rawQ
                rawSlope != null && rawSlope.isFinite() &&
                    (filterType == FilterType.LOW_SHELF || filterType == FilterType.HIGH_SHELF) ->
                    shelfSlopeToQ(rawSlope, gainDb)
                else -> 0.7071
            }

            result += EqBand(
                type = filterType,
                fc = fc,
                gainDb = gainDb,
                q = q.coerceIn(0.05, 20.0),
                enabled = true
            )
        }
        return result
    }

    internal fun parseBands(bandsArray: JsonArray): List<EqBand> {
        val result = ArrayList<EqBand>(bandsArray.size)
        for (element in bandsArray) {
            val obj = element as? JsonObject ?: continue
            val filterType = parseFilterType(obj.stringOrNull("type")) ?: continue
            val fc = obj.doubleOrNull("frequency") ?: obj.doubleOrNull("fc") ?: continue
            if (!fc.isFinite() || fc <= 0.0) continue
            val gainDb = obj.doubleOrNull("gain_db") ?: obj.doubleOrNull("gain") ?: 0.0
            if (!gainDb.isFinite()) continue

            val rawQ = obj.doubleOrNull("q")
            val rawSlope = obj.doubleOrNull("slope")
            val q = when {
                rawQ != null && rawQ.isFinite() && rawQ > 0.01 -> rawQ
                rawSlope != null && rawSlope.isFinite() &&
                    (filterType == FilterType.LOW_SHELF || filterType == FilterType.HIGH_SHELF) ->
                    shelfSlopeToQ(rawSlope, gainDb)
                else -> 0.7071
            }

            result += EqBand(
                type = filterType,
                fc = fc,
                gainDb = gainDb,
                q = q.coerceIn(0.05, 20.0),
                enabled = true
            )
        }
        return result
    }

    internal fun parseFilterType(raw: String?): FilterType? {
        return when (raw?.trim()?.lowercase(Locale.ROOT)) {
            "peak_dip", "peak", "pk", "peaking" -> FilterType.PEAK
            "low_shelf", "ls", "lsc", "lowshelf" -> FilterType.LOW_SHELF
            "high_shelf", "hs", "hsc", "highshelf" -> FilterType.HIGH_SHELF
            else -> null
        }
    }

    internal fun parseFormFactor(raw: String?): HeadphoneFormFactor {
        return when (raw?.trim()?.lowercase(Locale.ROOT)) {
            "over_the_ear", "over_ear", "over-ear", "circumaural" -> HeadphoneFormFactor.OVER_EAR
            "on_ear", "on-ear", "supra_aural", "supra-aural" -> HeadphoneFormFactor.ON_EAR
            "in_ear", "in-ear", "iem" -> HeadphoneFormFactor.IN_EAR
            "earbuds", "earbud" -> HeadphoneFormFactor.EARBUD
            else -> HeadphoneFormFactor.UNKNOWN
        }
    }

    /**
     * Converts an RBJ shelf slope parameter `S` into equivalent `Q` factor.
     */
    internal fun shelfSlopeToQ(slope: Double, gainDb: Double): Double {
        if (slope <= 0.0 || !slope.isFinite()) return 0.7071
        val a = 10.0.pow(gainDb / 40.0)
        val inner = (a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0
        return if (inner > 1e-9 && inner.isFinite()) {
            1.0 / sqrt(inner)
        } else {
            0.7071
        }
    }

    internal fun extractTargetCurve(details: String, author: String): String {
        val trimmed = details.trim()
        if (trimmed.isEmpty()) return author
        val firstSegment = trimmed.substringBefore('•').trim()
        return firstSegment.ifEmpty { trimmed }
    }

    private fun prettifyVendorId(vendorId: String): String {
        if (vendorId.isBlank()) return "Unknown"
        return vendorId.split('_', '-')
            .filter { it.isNotBlank() }
            .joinToString(" ") { part ->
                part.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
                }
            }
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        runCatching { this[key]?.jsonPrimitive?.content }.getOrNull()

    private fun JsonObject.doubleOrNull(key: String): Double? =
        runCatching { this[key]?.jsonPrimitive?.doubleOrNull }.getOrNull()
}
