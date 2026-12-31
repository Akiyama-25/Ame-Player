package Akari.NCM.player.core.eq

import kotlin.math.ln

/**
 * Bundled standard frequency-response target curves (65 log-spaced points from 20 Hz to 20 kHz,
 * normalized to 0 dB at 500 Hz) derived from official jaakkopasanen/AutoEq target datasets.
 */
object SquiglinkTargets {

    private val GRID_FREQS = doubleArrayOf(
        20.00, 22.28, 24.82, 27.65, 30.80, 34.31, 38.22, 42.58, 47.43, 52.83,
        58.85, 65.56, 73.03, 81.36, 90.63, 100.96, 112.47, 125.29, 139.57, 155.47,
        173.19, 192.93, 214.92, 239.42, 266.70, 297.10, 330.96, 368.68, 410.71, 457.51,
        509.66, 567.75, 632.46, 704.54, 784.84, 874.29, 973.94, 1084.94, 1208.59, 1346.34,
        1499.79, 1670.73, 1861.14, 2073.27, 2309.56, 2572.79, 2866.03, 3192.68, 3556.56, 3961.91,
        4413.47, 4916.49, 5476.84, 6101.06, 6796.42, 7571.03, 8433.93, 9395.18, 10465.98, 11658.83,
        12987.63, 14467.88, 16116.84, 17953.74, 20000.00
    )

    private val LOG_GRID_FREQS = DoubleArray(GRID_FREQS.size) { ln(GRID_FREQS[it]) }

    private val HARMAN_IE_2019 = doubleArrayOf(
        9.02, 9.09, 9.13, 9.13, 9.12, 9.05, 8.91, 8.67, 8.30, 7.83,
        7.34, 6.74, 6.10, 5.49, 4.86, 4.16, 3.51, 2.83, 2.18, 1.66,
        1.12, 0.60, 0.19, -0.10, -0.25, -0.30, -0.29, -0.24, -0.18, -0.09,
        0.03, 0.16, 0.31, 0.50, 0.72, 0.98, 1.31, 1.73, 2.34, 3.11,
        3.96, 4.98, 6.25, 7.64, 8.92, 9.94, 10.56, 10.83, 10.71, 10.33,
        9.83, 9.22, 8.65, 8.04, 7.12, 5.75, 4.11, 2.00, -0.29, -2.59,
        -4.71, -6.68, -8.98, -13.02, -19.20
    )

    private val ORATORY_IE = doubleArrayOf(
        8.67, 8.68, 8.64, 8.56, 8.56, 8.49, 8.44, 8.44, 8.35, 8.19,
        8.06, 7.88, 7.61, 7.29, 6.95, 6.46, 5.93, 5.34, 4.61, 3.94,
        3.26, 2.62, 1.99, 1.41, 0.97, 0.57, 0.31, 0.12, 0.03, 0.02,
        -0.02, -0.00, 0.01, 0.06, 0.08, 0.21, 0.28, 0.48, 0.60, 0.85,
        1.50, 2.55, 3.67, 4.92, 6.04, 7.07, 7.73, 8.02, 7.98, 7.75,
        7.40, 7.04, 6.68, 6.32, 5.89, 4.77, 3.06, 1.13, -0.90, -2.79,
        -4.98, -6.91, -8.90, -11.48, -15.18
    )

    private val HARMAN_OE_2018 = doubleArrayOf(
        4.70, 4.88, 4.86, 4.83, 4.79, 4.71, 4.60, 4.48, 4.29, 4.04,
        3.78, 3.47, 3.13, 2.77, 2.35, 1.84, 1.31, 0.74, 0.21, -0.20,
        -0.62, -1.00, -1.22, -1.23, -1.06, -0.85, -0.60, -0.40, -0.26, -0.13,
        0.03, 0.22, 0.39, 0.54, 0.65, 0.71, 0.81, 1.03, 1.48, 2.15,
        2.94, 3.95, 5.20, 6.49, 7.60, 8.43, 9.00, 9.35, 9.40, 9.07,
        8.39, 7.45, 6.58, 5.82, 4.92, 3.82, 2.67, 1.21, -0.63, -2.81,
        -4.91, -6.62, -8.51, -12.71, -22.08
    )

    private val ORATORY_OE = doubleArrayOf(
        -0.92, -0.80, -0.69, -0.58, -0.55, -0.59, -0.64, -0.68, -0.77, -0.90,
        -0.96, -1.01, -1.01, -0.93, -0.85, -0.75, -0.70, -0.70, -0.69, -0.70,
        -0.76, -0.92, -0.99, -1.00, -0.88, -0.72, -0.56, -0.37, -0.26, -0.14,
        0.02, 0.21, 0.37, 0.48, 0.64, 0.68, 0.70, 0.92, 1.38, 2.07,
        2.86, 3.86, 5.09, 6.38, 7.49, 8.32, 8.86, 9.14, 9.11, 8.67,
        7.89, 6.87, 5.89, 5.03, 4.01, 2.79, 1.50, -0.07, -1.70, -3.32,
        -4.95, -6.56, -8.18, -9.81, -11.39
    )

    private val JM1_5128 = doubleArrayOf(
        4.45, 4.46, 4.47, 4.48, 4.48, 4.48, 4.46, 4.42, 4.36, 4.24,
        4.07, 3.81, 3.45, 2.98, 2.41, 1.77, 1.11, 0.49, -0.04, -0.45,
        -0.73, -0.91, -0.99, -1.01, -0.96, -0.88, -0.76, -0.61, -0.43, -0.21,
        0.05, 0.32, 0.59, 0.82, 1.02, 1.20, 1.45, 1.85, 2.38, 3.00,
        3.69, 4.47, 5.44, 6.70, 7.98, 8.89, 9.52, 9.84, 9.45, 8.53,
        7.47, 6.53, 5.88, 5.53, 5.48, 5.54, 4.94, 3.52, 1.88, 0.26,
        -1.02, -1.98, -3.04, -4.41, -7.25
    )

    private val DF_5128_TILT = doubleArrayOf(
        2.23, 2.09, 1.94, 1.81, 1.67, 1.53, 1.39, 1.26, 1.13, 1.00,
        0.87, 0.74, 0.62, 0.49, 0.38, 0.26, 0.15, 0.05, -0.06, -0.15,
        -0.22, -0.28, -0.32, -0.36, -0.38, -0.38, -0.36, -0.31, -0.26, -0.14,
        0.03, 0.28, 0.62, 0.93, 1.13, 1.01, 0.82, 1.28, 1.97, 2.23,
        2.70, 4.09, 4.82, 6.30, 7.95, 9.99, 11.34, 11.12, 10.07, 9.04,
        8.26, 7.74, 7.22, 6.16, 5.59, 6.15, 5.69, 1.09, 2.99, -0.60,
        -1.73, -3.26, -3.35, -6.23, -8.79
    )

    /**
     * Resolves [SquigTargetCurve.AUTO] to the acoustically appropriate target for the given
     * measurement [rig] and [formFactor].
     */
    fun resolveEffectiveTarget(
        requested: SquigTargetCurve,
        rig: SquigMeasurementRig,
        formFactor: HeadphoneFormFactor
    ): SquigTargetCurve {
        if (requested != SquigTargetCurve.AUTO) return requested
        return when {
            rig == SquigMeasurementRig.BK_5128 -> SquigTargetCurve.JM1_5128
            rig == SquigMeasurementRig.OVER_EAR_GRAS ||
                formFactor == HeadphoneFormFactor.OVER_EAR ||
                formFactor == HeadphoneFormFactor.ON_EAR -> SquigTargetCurve.HARMAN_OE_2018
            else -> SquigTargetCurve.HARMAN_IE_2019
        }
    }

    /**
     * Evaluates the target curve (normalized to 0 dB at 500 Hz) at [freqHz] using
     * log-frequency linear interpolation.
     */
    fun evaluateDb(target: SquigTargetCurve, freqHz: Double): Double {
        val values = when (target) {
            SquigTargetCurve.AUTO,
            SquigTargetCurve.HARMAN_IE_2019 -> HARMAN_IE_2019
            SquigTargetCurve.ORATORY_IE -> ORATORY_IE
            SquigTargetCurve.HARMAN_OE_2018 -> HARMAN_OE_2018
            SquigTargetCurve.ORATORY_OE -> ORATORY_OE
            SquigTargetCurve.JM1_5128 -> JM1_5128
            SquigTargetCurve.DF_5128_TILT -> DF_5128_TILT
        }
        val clamped = freqHz.coerceIn(GRID_FREQS.first(), GRID_FREQS.last())
        if (clamped <= GRID_FREQS.first()) return values.first()
        if (clamped >= GRID_FREQS.last()) return values.last()

        val logF = ln(clamped)
        var lo = 0
        var hi = LOG_GRID_FREQS.lastIndex
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (LOG_GRID_FREQS[mid] <= logF) lo = mid else hi = mid
        }
        val denom = LOG_GRID_FREQS[hi] - LOG_GRID_FREQS[lo]
        if (denom <= 1e-12) return values[lo]
        val t = (logF - LOG_GRID_FREQS[lo]) / denom
        return values[lo] + t * (values[hi] - values[lo])
    }
}
