package Akari.NCM.player.core.eq

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import java.util.Locale
import kotlin.math.abs

@Serializable
enum class FilterType {
    PEAK,
    LOW_SHELF,
    HIGH_SHELF
}

@Serializable
@Immutable
data class EqBand(
    val type: FilterType = FilterType.PEAK,
    val fc: Double = 1000.0,
    val gainDb: Double = 0.0,
    val q: Double = 1.41,
    val enabled: Boolean = true
) {
    fun inverted(): EqBand = copy(gainDb = -gainDb)
}

@Serializable
enum class EqMode {
    MANUAL,
    HEADPHONE_CORRECTION,
    HEADPHONE_MATCH
}

@Serializable
enum class ManualEqStyle {
    GRAPHIC,
    PARAMETRIC
}

@Serializable
enum class HeadphoneFormFactor {
    OVER_EAR,
    ON_EAR,
    IN_EAR,
    EARBUD,
    UNKNOWN
}

@Serializable
enum class MatchCompatibility {
    EXACT,
    CROSS_AUTHOR,
    CROSS_TARGET,
    CROSS_FORM_FACTOR
}

@Serializable
enum class EqOutputRouteStatus {
    BIT_PERFECT_DIRECT,
    USB_EXCLUSIVE_DSP_EQ,
    USB_EXCLUSIVE_SW_VOLUME,
    SYSTEM_DSP_EQ,
    SYSTEM_BYPASS
}

@Serializable
enum class EqCatalogSource {
    SQUIGLINK,
    OPRA
}

@Serializable
enum class SquigMeasurementRig(val shortLabel: String) {
    IEC_711("711"),
    BK_5128("5128"),
    OVER_EAR_GRAS("头戴")
}

@Serializable
enum class SquigChannelFileStyle {
    LR_PLAIN,
    LR_NUMBERED,
    SINGLE_TXT
}

@Serializable
enum class SquigTargetCurve(val displayName: String, val shortLabel: String) {
    AUTO("自动匹配目标", "自动"),
    HARMAN_IE_2019("Harman IE 2019", "Harman IE"),
    ORATORY_IE("oratory1990 In-Ear", "oratory IE"),
    JM1_5128("JM-1 + Harman (5128)", "JM-1"),
    HARMAN_OE_2018("Harman OE 2018", "Harman OE"),
    ORATORY_OE("oratory1990 Optimum HiFi", "Optimum OE"),
    DF_5128_TILT("DF 5128 (-1 dB/oct)", "DF 5128")
}

@Serializable
@Immutable
data class SquigMeasurementRef(
    val siteId: String,
    val siteName: String,
    val dataBaseUrl: String,
    val fileStem: String,
    val rig: SquigMeasurementRig = SquigMeasurementRig.IEC_711,
    val preferredChannelStyle: SquigChannelFileStyle = SquigChannelFileStyle.LR_PLAIN
)

@Serializable
@Immutable
data class OpraHeadphonePreset(
    val id: String,
    val vendor: String,
    val model: String,
    val formFactor: HeadphoneFormFactor = HeadphoneFormFactor.UNKNOWN,
    val author: String,
    val targetCurve: String,
    val source: String = "OPRA",
    val bands: List<EqBand>,
    val originalPreampDb: Double = 0.0,
    val license: String = "CC BY-SA 4.0",
    val squigMeasurement: SquigMeasurementRef? = null
) {
    @Transient
    val displayName: String = if (vendor.isBlank()) {
        model.trim()
    } else if (model.trim().startsWith(vendor.trim(), ignoreCase = true)) {
        model.trim()
    } else {
        "$vendor $model".trim()
    }

    @Transient
    internal val searchIndex: String =
        "$displayName\u0000$vendor\u0000$model\u0000$author\u0000$targetCurve\u0000$source".lowercase(Locale.ROOT)
}

@Serializable
@Immutable
data class UserEqPreset(
    val id: String,
    val name: String,
    val bands: List<EqBand>,
    val autoPreamp: Boolean = true,
    val manualPreampDb: Double = 0.0,
    val preampOffsetDb: Double = 0.0,
    val manualEqStyle: ManualEqStyle = ManualEqStyle.PARAMETRIC,
    val graphicEqGainsDb: List<Double> = emptyList()
)

@Immutable
data class HeadphoneMatchResult(
    val bands: List<EqBand>,
    val autoPreampDb: Double,
    val peakGainDb: Double,
    val compatibility: MatchCompatibility,
    val warnings: List<String>,
    val sourceA: OpraHeadphonePreset,
    val targetB: OpraHeadphonePreset? = null
)

@Stable
data class EqState(
    val isEnabled: Boolean = false,
    val mode: EqMode = EqMode.MANUAL,
    val manualEqStyle: ManualEqStyle = ManualEqStyle.PARAMETRIC,
    val manualBands: List<EqBand> = emptyList(),
    val graphicEqGainsDb: List<Double> = GraphicEqDefaults.FLAT_GAINS,
    val activeBands: List<EqBand> = emptyList(),
    val autoPreampEnabled: Boolean = true,
    val autoPreampDb: Double = 0.0,
    val preampOffsetDb: Double = 0.0,
    val manualPreampDb: Double = 0.0,
    val effectivePreampDb: Double = 0.0,
    val peakGainDb: Double = 0.0,
    val hasHighBoostWarning: Boolean = false,
    val selectedHeadphoneA: OpraHeadphonePreset? = null,
    val selectedHeadphoneB: OpraHeadphonePreset? = null,
    val matchCompatibility: MatchCompatibility? = null,
    val matchWarnings: List<String> = emptyList(),
    val userPresets: List<UserEqPreset> = emptyList(),
    val rememberPerOutputDevice: Boolean = true,
    val activeOutputDeviceKey: String? = null,
    val activeOutputDeviceName: String? = null,
    val activeOutputDeviceType: AudioOutputDeviceType = AudioOutputDeviceType.BUILTIN_SPEAKER,
    val savedDeviceProfileCount: Int = 0,
    val preferUsbHardwareVolume: Boolean = false,
    val isUsbHardwareVolumeActive: Boolean = false,
    val outputRouteStatus: EqOutputRouteStatus = EqOutputRouteStatus.SYSTEM_BYPASS,
    val catalogSource: EqCatalogSource = EqCatalogSource.SQUIGLINK,
    val squigTargetCurve: SquigTargetCurve = SquigTargetCurve.AUTO,
    val isFittingSquigEq: Boolean = false,
    val isOpraLoading: Boolean = false,
    val opraError: String? = null,
    val opraCatalog: List<OpraHeadphonePreset> = emptyList()
) {
    val isActive: Boolean
        get() = isEnabled && (activeBands.any { it.enabled && abs(it.gainDb) >= 1e-4 } || abs(effectivePreampDb) >= 1e-4)
}

interface EqBackend {
    fun apply(bands: List<EqBand>, preampDb: Double)
    fun bypass()
}
