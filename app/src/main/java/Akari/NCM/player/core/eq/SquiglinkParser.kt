package Akari.NCM.player.core.eq

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln

data class SquigSiteConfig(
    val id: String,
    val name: String,
    val dataBaseUrl: String,
    val formFactor: HeadphoneFormFactor,
    val rig: SquigMeasurementRig,
    val preferredChannelStyle: SquigChannelFileStyle = SquigChannelFileStyle.LR_PLAIN
)

/**
 * Parses Squig.link `phone_book.json` catalogs and REW / Squig.link TSV/CSV frequency response
 * `.txt` measurement files.
 */
object SquiglinkParser {

    const val SQUIGLINK_SOURCE = "Squig.link"
    const val SQUIGLINK_LICENSE = "Squig.link Community Measurements"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /**
     * Parses a Squig.link `phone_book.json` array into lazy [OpraHeadphonePreset] entries
     * carrying [SquigMeasurementRef] metadata (with empty `bands` until selected and fitted).
     */
    fun parsePhoneBookJson(
        jsonText: String,
        site: SquigSiteConfig,
        requestedTarget: SquigTargetCurve = SquigTargetCurve.AUTO
    ): List<OpraHeadphonePreset> {
        val root = runCatching { json.parseToJsonElement(jsonText) }.getOrNull() as? JsonArray
            ?: return emptyList()

        val effectiveTarget = SquiglinkTargets.resolveEffectiveTarget(
            requested = requestedTarget,
            rig = site.rig,
            formFactor = site.formFactor
        )
        val targetLabel = "${effectiveTarget.displayName} (${site.rig.shortLabel})"

        val results = ArrayList<OpraHeadphonePreset>(512)
        val seenIds = HashSet<String>(512)

        for (brandEl in root) {
            val brandObj = brandEl as? JsonObject ?: continue
            val vendor = brandObj.stringField("name").trim()
            val phones = brandObj["phones"] as? JsonArray ?: continue

            for (phoneEl in phones) {
                val phoneObj = phoneEl as? JsonObject ?: continue
                val baseModel = extractModelName(phoneObj["name"]).trim()
                val files = extractStringList(phoneObj["file"])
                if (files.isEmpty()) continue

                val suffixes = extractStringList(phoneObj["suffix"])
                val prefixes = extractStringList(phoneObj["prefix"])

                for (idx in files.indices) {
                    val fileStem = files[idx].trim()
                    if (fileStem.isEmpty()) continue

                    val variantSuffix = suffixes.getOrNull(idx)?.trim().orEmpty()
                    val variantPrefix = prefixes.getOrNull(idx)?.trim().orEmpty()
                    val modelName = buildVariantModelName(
                        baseModel = baseModel.ifEmpty { fileStem },
                        prefix = variantPrefix,
                        suffix = variantSuffix
                    )
                    val id = buildPresetId(site.id, fileStem)
                    if (!seenIds.add(id)) continue

                    results.add(
                        OpraHeadphonePreset(
                            id = id,
                            vendor = vendor,
                            model = modelName,
                            formFactor = site.formFactor,
                            author = site.name,
                            targetCurve = targetLabel,
                            source = SQUIGLINK_SOURCE,
                            bands = emptyList(),
                            originalPreampDb = 0.0,
                            license = SQUIGLINK_LICENSE,
                            squigMeasurement = SquigMeasurementRef(
                                siteId = site.id,
                                siteName = site.name,
                                dataBaseUrl = site.dataBaseUrl.trimEnd('/'),
                                fileStem = fileStem,
                                rig = site.rig,
                                preferredChannelStyle = site.preferredChannelStyle
                            )
                        )
                    )
                }
            }
        }
        return results
    }

    /**
     * Parses a Squig.link / REW frequency response `.txt` (or `.csv`) file into sorted
     * `(freqHz, splDb)` points within the audible spectrum.
     */
    fun parseMeasurementTxt(text: String): List<EqResponseCalculator.FrequencyPoint> {
        val raw = ArrayList<EqResponseCalculator.FrequencyPoint>(512)
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trimStart('\uFEFF').trim()
            if (line.isEmpty()) continue
            val firstChar = line[0]
            if (firstChar == '*' || firstChar == '#' || firstChar == '/' || firstChar.isLetter()) {
                continue
            }
            val parsed = parseDataLine(line) ?: continue
            if (parsed.freqHz in 10.0..24000.0 && parsed.gainDb.isFinite()) {
                raw.add(parsed)
            }
        }
        if (raw.size < 8) return emptyList()
        raw.sortBy { it.freqHz }

        val deduped = ArrayList<EqResponseCalculator.FrequencyPoint>(raw.size)
        for (pt in raw) {
            if (deduped.isEmpty() || pt.freqHz - deduped.last().freqHz > 1e-4) {
                deduped.add(pt)
            }
        }
        return deduped
    }

    /**
     * Averages left and right channel frequency responses on a common 240-point log-spaced
     * frequency grid (20 Hz to 20 kHz). Falls back cleanly if only one channel is present.
     */
    fun averageStereoCurves(
        left: List<EqResponseCalculator.FrequencyPoint>?,
        right: List<EqResponseCalculator.FrequencyPoint>?
    ): List<EqResponseCalculator.FrequencyPoint> {
        val validLeft = left?.takeIf { it.size >= 8 }
        val validRight = right?.takeIf { it.size >= 8 }
        if (validLeft == null && validRight == null) return emptyList()
        if (validLeft == null) return validRight!!
        if (validRight == null) return validLeft

        val points = 240
        val minF = maxOf(20.0, maxOf(validLeft.first().freqHz, validRight.first().freqHz))
        val maxF = minOf(20000.0, minOf(validLeft.last().freqHz, validRight.last().freqHz))
        if (maxF <= minF) return validLeft

        val lnMin = ln(minF)
        val lnMax = ln(maxF)
        return List(points) { i ->
            val t = i.toDouble() / (points - 1).toDouble()
            val f = exp(lnMin + t * (lnMax - lnMin))
            val lDb = interpolateDb(validLeft, f)
            val rDb = interpolateDb(validRight, f)
            EqResponseCalculator.FrequencyPoint(f, 0.5 * (lDb + rDb))
        }
    }

    /**
     * Log-frequency linear interpolation of a sorted [curve] at [freqHz].
     */
    fun interpolateDb(
        curve: List<EqResponseCalculator.FrequencyPoint>,
        freqHz: Double
    ): Double {
        if (curve.isEmpty()) return 0.0
        if (freqHz <= curve.first().freqHz) return curve.first().gainDb
        if (freqHz >= curve.last().freqHz) return curve.last().gainDb

        var lo = 0
        var hi = curve.lastIndex
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (curve[mid].freqHz <= freqHz) lo = mid else hi = mid
        }
        val p0 = curve[lo]
        val p1 = curve[hi]
        val denom = ln(p1.freqHz) - ln(p0.freqHz)
        if (denom <= 1e-12) return p0.gainDb
        val t = (ln(freqHz) - ln(p0.freqHz)) / denom
        return p0.gainDb + t * (p1.gainDb - p0.gainDb)
    }

    private fun parseDataLine(line: String): EqResponseCalculator.FrequencyPoint? {
        var idx = 0
        val len = line.length
        while (idx < len && isDelimiter(line[idx])) idx++
        val start1 = idx
        while (idx < len && !isDelimiter(line[idx])) idx++
        if (idx <= start1) return null
        val freq = line.substring(start1, idx).toDoubleOrNull() ?: return null

        while (idx < len && isDelimiter(line[idx])) idx++
        val start2 = idx
        while (idx < len && !isDelimiter(line[idx])) idx++
        if (idx <= start2) return null
        val db = line.substring(start2, idx).toDoubleOrNull() ?: return null

        return EqResponseCalculator.FrequencyPoint(freq, db)
    }

    private fun isDelimiter(c: Char): Boolean {
        return c == '\t' || c == ',' || c == ';' || c == ' '
    }

    private fun buildPresetId(siteId: String, fileStem: String): String {
        val normStem = fileStem.trim().lowercase(Locale.ROOT)
        return "squig:$siteId:$normStem"
    }

    private fun buildVariantModelName(
        baseModel: String,
        prefix: String,
        suffix: String
    ): String {
        val parts = ArrayList<String>(3)
        if (prefix.isNotEmpty() && !baseModel.startsWith(prefix, ignoreCase = true)) {
            parts.add(prefix)
        }
        parts.add(baseModel)
        if (suffix.isNotEmpty() && !baseModel.endsWith(suffix, ignoreCase = true)) {
            parts.add(suffix)
        }
        return parts.joinToString(" ").trim()
    }

    private fun JsonObject.stringField(key: String): String {
        return (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
    }

    private fun extractModelName(element: JsonElement?): String {
        return when (element) {
            is JsonPrimitive -> element.contentOrNull.orEmpty()
            is JsonArray -> element.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            else -> ""
        }
    }

    private fun extractStringList(element: JsonElement?): List<String> {
        return when (element) {
            is JsonPrimitive -> {
                val s = element.contentOrNull
                if (s != null) listOf(s) else emptyList()
            }
            is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            else -> emptyList()
        }
    }
}
