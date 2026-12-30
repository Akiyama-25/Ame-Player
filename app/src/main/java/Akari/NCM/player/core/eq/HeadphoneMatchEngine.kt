package Akari.NCM.player.core.eq

import java.util.Locale
import kotlin.math.abs

object HeadphoneMatchEngine {

    private const val HIGH_BOOST_THRESHOLD_DB = 6.0
    private const val DEFAULT_HEADROOM_DB = 0.5

    /**
     * Builds a single-headphone correction EQ from [sourceA], discarding its original preamp
     * and recomputing a safe auto-preamp based on the actual RBJ frequency response.
     */
    fun buildCorrection(
        sourceA: OpraHeadphonePreset,
        sampleRate: Double = 48000.0
    ): HeadphoneMatchResult {
        val analysis = EqResponseCalculator.analyzePreamp(
            bands = sourceA.bands,
            sampleRate = sampleRate,
            headroomDb = DEFAULT_HEADROOM_DB,
            highBoostThresholdDb = HIGH_BOOST_THRESHOLD_DB
        )
        val warnings = mutableListOf<String>()
        if (analysis.hasHighBoostWarning) {
            warnings += String.format(
                Locale.US,
                "当前提升峰值达 +%.1f dB（超过 +6.0 dB），已自动降低前级增益以防削波。",
                analysis.peakGainDb
            )
        }
        return HeadphoneMatchResult(
            bands = sourceA.bands,
            autoPreampDb = analysis.autoPreampDb,
            peakGainDb = analysis.peakGainDb,
            compatibility = MatchCompatibility.EXACT,
            warnings = warnings,
            sourceA = sourceA,
            targetB = null
        )
    }

    /**
     * Builds an A → B headphone simulation EQ by cascading [sourceA]'s correction filter
     * with the inverted response of [targetB], discarding both original preamps and
     * recomputing a safe combined auto-preamp.
     */
    fun buildMatch(
        sourceA: OpraHeadphonePreset,
        targetB: OpraHeadphonePreset,
        sampleRate: Double = 48000.0
    ): HeadphoneMatchResult {
        val combinedBands = sourceA.bands + targetB.bands.map { it.inverted() }
        val analysis = EqResponseCalculator.analyzePreamp(
            bands = combinedBands,
            sampleRate = sampleRate,
            headroomDb = DEFAULT_HEADROOM_DB,
            highBoostThresholdDb = HIGH_BOOST_THRESHOLD_DB
        )

        val sameAuthor = normalize(sourceA.author) == normalize(targetB.author)
        val sameTarget = normalize(sourceA.targetCurve) == normalize(targetB.targetCurve)
        val formA = sourceA.formFactor
        val formB = targetB.formFactor
        val formFactorKnownBoth = formA != HeadphoneFormFactor.UNKNOWN && formB != HeadphoneFormFactor.UNKNOWN
        val isOverVsInEar = formFactorKnownBoth && isOverOrOnEar(formA) != isOverOrOnEar(formB)
        val isCrossFormFactor = formFactorKnownBoth && formA != formB

        val compatibility = when {
            isCrossFormFactor -> MatchCompatibility.CROSS_FORM_FACTOR
            !sameTarget && sourceA.targetCurve.isNotBlank() && targetB.targetCurve.isNotBlank() ->
                MatchCompatibility.CROSS_TARGET
            !sameAuthor -> MatchCompatibility.CROSS_AUTHOR
            else -> MatchCompatibility.EXACT
        }

        val warnings = mutableListOf<String>()
        if (!sameAuthor) {
            warnings += "跨作者匹配（${sourceA.author} vs ${targetB.author}）：不同来源的测量设备与补偿方式可能存在差异。"
        }
        if (!sameTarget && sourceA.targetCurve.isNotBlank() && targetB.targetCurve.isNotBlank()) {
            warnings += "跨目标曲线/测量源匹配（${sourceA.targetCurve} vs ${targetB.targetCurve}）：频响基准不一致，模拟准确度可能下降。"
        }
        if (isOverVsInEar) {
            warnings += "跨形态匹配（头戴式 vs 入耳/耳塞式）：耦合声学环境与耳道共振差异较大，仅供参考。"
        } else if (isCrossFormFactor) {
            warnings += "跨佩戴形态匹配（${formFactorLabel(formA)} vs ${formFactorLabel(formB)}）：建议以实际听感为准。"
        }
        if (analysis.hasHighBoostWarning) {
            warnings += String.format(
                Locale.US,
                "叠加后峰值提升达 +%.1f dB（超过 +6.0 dB），已自动压低前级增益 %.1f dB 以防削波。",
                analysis.peakGainDb,
                abs(analysis.autoPreampDb)
            )
        }
        warnings += "10 kHz 以上频段受测量耦合器与个体佩戴差异影响较大，模拟结果仅供参考。"

        return HeadphoneMatchResult(
            bands = combinedBands,
            autoPreampDb = analysis.autoPreampDb,
            peakGainDb = analysis.peakGainDb,
            compatibility = compatibility,
            warnings = warnings,
            sourceA = sourceA,
            targetB = targetB
        )
    }

    /**
     * Filters candidate target headphones (B) for a given [sourceA].
     * Always excludes [sourceA] itself.
     */
    fun filterCompatibleTargets(
        sourceA: OpraHeadphonePreset,
        catalog: List<OpraHeadphonePreset>,
        strictSameSourceAndTarget: Boolean
    ): List<OpraHeadphonePreset> {
        val normAuthor = normalize(sourceA.author)
        val normTarget = normalize(sourceA.targetCurve)
        return catalog.filter { candidate ->
            if (candidate.id == sourceA.id) return@filter false
            if (!strictSameSourceAndTarget) return@filter true
            normalize(candidate.author) == normAuthor &&
                normalize(candidate.targetCurve) == normTarget
        }
    }

    private fun normalize(value: String): String = value.trim().lowercase(Locale.ROOT)

    private fun isOverOrOnEar(formFactor: HeadphoneFormFactor): Boolean {
        return formFactor == HeadphoneFormFactor.OVER_EAR || formFactor == HeadphoneFormFactor.ON_EAR
    }

    private fun formFactorLabel(formFactor: HeadphoneFormFactor): String = when (formFactor) {
        HeadphoneFormFactor.OVER_EAR -> "头戴式"
        HeadphoneFormFactor.ON_EAR -> "压耳式"
        HeadphoneFormFactor.IN_EAR -> "入耳式"
        HeadphoneFormFactor.EARBUD -> "平头塞"
        HeadphoneFormFactor.UNKNOWN -> "未知"
    }
}
