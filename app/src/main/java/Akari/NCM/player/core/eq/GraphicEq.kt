package Akari.NCM.player.core.eq

import androidx.compose.runtime.Immutable
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Standard 10-band octave graphic equalizer specification (31 Hz ~ 16 kHz)
 * backed by the existing double-precision RBJ peaking biquad DSP chain.
 */
object GraphicEqDefaults {
    const val BAND_COUNT = 10
    const val DEFAULT_Q = 1.41
    const val MIN_GAIN_DB = -12.0
    const val MAX_GAIN_DB = 12.0
    const val GAIN_STEP_DB = 0.5
    const val ZERO_EPSILON_DB = 0.05

    val FREQUENCIES_HZ: List<Double> = listOf(
        31.0,
        62.0,
        125.0,
        250.0,
        500.0,
        1000.0,
        2000.0,
        4000.0,
        8000.0,
        16000.0
    )

    val FREQUENCY_LABELS: List<String> = listOf(
        "31",
        "62",
        "125",
        "250",
        "500",
        "1k",
        "2k",
        "4k",
        "8k",
        "16k"
    )

    val FLAT_GAINS: List<Double> = List(BAND_COUNT) { 0.0 }

    /**
     * Normalizes an arbitrary gain list to exactly [BAND_COUNT] finite, clamped dB values.
     */
    fun normalizeGains(gains: List<Double>): List<Double> {
        return List(BAND_COUNT) { index ->
            val raw = gains.getOrNull(index) ?: 0.0
            if (!raw.isFinite()) {
                0.0
            } else {
                val clamped = raw.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
                if (abs(clamped) < ZERO_EPSILON_DB) 0.0 else clamped
            }
        }
    }

    /**
     * Snaps a raw dB value to [stepDb] increments with clean zero snapping.
     */
    fun snapGainDb(rawDb: Double, stepDb: Double = GAIN_STEP_DB): Double {
        if (!rawDb.isFinite()) return 0.0
        val clamped = rawDb.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        val safeStep = if (stepDb.isFinite() && stepDb > 0.0) stepDb else GAIN_STEP_DB
        val snapped = (clamped / safeStep).roundToInt() * safeStep
        val bounded = snapped.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        return if (abs(bounded) < ZERO_EPSILON_DB) 0.0 else bounded
    }

    /**
     * Converts the 10-band gain values into RBJ peaking [EqBand] filters.
     */
    fun toEqBands(
        gains: List<Double>,
        includeZeroBands: Boolean = true
    ): List<EqBand> {
        val normalized = normalizeGains(gains)
        val result = ArrayList<EqBand>(BAND_COUNT)
        for (i in 0 until BAND_COUNT) {
            val gain = normalized[i]
            if (!includeZeroBands && abs(gain) < ZERO_EPSILON_DB) continue
            result.add(
                EqBand(
                    type = FilterType.PEAK,
                    fc = FREQUENCIES_HZ[i],
                    gainDb = gain,
                    q = DEFAULT_Q,
                    enabled = true
                )
            )
        }
        return result
    }

    fun hasAnyBoostOrCut(gains: List<Double>): Boolean {
        return normalizeGains(gains).any { abs(it) >= ZERO_EPSILON_DB }
    }
}

@Immutable
data class GraphicEqPreset(
    val id: String,
    val name: String,
    val gainsDb: List<Double>
) {
    init {
        require(gainsDb.size == GraphicEqDefaults.BAND_COUNT) {
            "GraphicEqPreset '$id' must have exactly ${GraphicEqDefaults.BAND_COUNT} bands"
        }
    }
}

object GraphicEqPresets {

    val BUILT_IN: List<GraphicEqPreset> = listOf(
        GraphicEqPreset(
            id = "flat",
            name = "平坦",
            gainsDb = listOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        ),
        GraphicEqPreset(
            id = "pop",
            name = "流行",
            gainsDb = listOf(-1.0, 1.5, 3.0, 2.5, 0.5, -0.5, 1.0, 2.0, 2.5, 1.5)
        ),
        GraphicEqPreset(
            id = "rock",
            name = "摇滚",
            gainsDb = listOf(4.0, 3.0, 1.5, -1.0, -1.5, 0.5, 2.5, 3.5, 4.0, 3.0)
        ),
        GraphicEqPreset(
            id = "bass_boost",
            name = "低音增强",
            gainsDb = listOf(5.5, 4.5, 3.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.5, 0.5)
        ),
        GraphicEqPreset(
            id = "vocal",
            name = "清澈人声",
            gainsDb = listOf(-2.0, -1.5, -0.5, 1.0, 2.5, 3.5, 3.0, 1.5, 0.5, -0.5)
        ),
        GraphicEqPreset(
            id = "classical",
            name = "古典",
            gainsDb = listOf(2.0, 1.5, 0.5, 0.0, -0.5, 0.0, 1.0, 2.0, 2.5, 3.0)
        ),
        GraphicEqPreset(
            id = "jazz",
            name = "爵士",
            gainsDb = listOf(2.5, 2.0, 1.0, 1.5, -1.0, -0.5, 0.5, 1.5, 2.5, 2.0)
        ),
        GraphicEqPreset(
            id = "electronic",
            name = "电子",
            gainsDb = listOf(4.5, 3.5, 1.0, -1.0, -1.5, 0.5, 1.5, 3.0, 4.0, 3.5)
        ),
        GraphicEqPreset(
            id = "acg",
            name = "ACG",
            gainsDb = listOf(2.5, 2.0, 0.5, -0.5, 0.5, 2.0, 3.0, 2.5, 3.0, 2.0)
        ),
        GraphicEqPreset(
            id = "acoustic",
            name = "原声",
            gainsDb = listOf(1.5, 1.5, 1.0, 0.5, 1.0, 1.5, 2.0, 2.5, 2.0, 1.5)
        ),
        GraphicEqPreset(
            id = "soft",
            name = "柔和夜间",
            gainsDb = listOf(-1.5, 0.5, 1.5, 1.0, 0.5, 0.0, -1.0, -2.0, -3.0, -3.5)
        )
    )

    fun matchPreset(
        gains: List<Double>,
        toleranceDb: Double = GraphicEqDefaults.ZERO_EPSILON_DB
    ): GraphicEqPreset? {
        val normalized = GraphicEqDefaults.normalizeGains(gains)
        return BUILT_IN.firstOrNull { preset ->
            preset.gainsDb.indices.all { i ->
                abs(preset.gainsDb[i] - normalized[i]) <= toleranceDb
            }
        }
    }
}
