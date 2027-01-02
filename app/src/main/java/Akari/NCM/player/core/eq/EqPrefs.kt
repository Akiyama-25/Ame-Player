package Akari.NCM.player.core.eq

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class AudioDeviceEqProfile(
    val deviceKey: String,
    val deviceName: String = "",
    val mode: EqMode = EqMode.MANUAL,
    val manualEqStyle: ManualEqStyle = ManualEqStyle.PARAMETRIC,
    val eqEnabled: Boolean = false,
    val autoPreampEnabled: Boolean = true,
    val manualPreampDb: Double = 0.0,
    val preampOffsetDb: Double = 0.0,
    val manualBands: List<EqBand> = emptyList(),
    val graphicEqGainsDb: List<Double> = GraphicEqDefaults.FLAT_GAINS,
    val activeOpraHeadphoneA: OpraHeadphonePreset? = null,
    val activeOpraHeadphoneB: OpraHeadphonePreset? = null
)

typealias UsbDeviceEqProfile = AudioDeviceEqProfile

/**
 * Persistent storage for EQ settings, user presets, per-output-device profiles,
 * and ONLY the currently active OPRA preset(s).
 *
 * Never persists the full OPRA catalog. Calling [clearActiveOpraCache] immediately
 * deletes the active OPRA preset entries from storage when not in use.
 *
 * Falls back to an in-memory map if [init] has not been called (e.g. pure JVM unit tests).
 */
object EqPrefs {

    private const val PREFS_NAME = "ame_eq_prefs"

    private const val KEY_EQ_ENABLED = "eq_enabled"
    private const val KEY_EQ_MODE = "eq_mode"
    private const val KEY_MANUAL_EQ_STYLE = "manual_eq_style"
    private const val KEY_MANUAL_BANDS = "manual_bands"
    private const val KEY_GRAPHIC_EQ_GAINS_DB = "graphic_eq_gains_db"
    private const val KEY_AUTO_PREAMP_ENABLED = "auto_preamp_enabled"
    private const val KEY_MANUAL_PREAMP_DB = "manual_preamp_db"
    private const val KEY_PREAMP_OFFSET_DB = "preamp_offset_db"
    private const val KEY_USER_PRESETS = "user_presets"
    // Keep existing storage key name so existing user preferences migrate seamlessly.
    private const val KEY_REMEMBER_PER_OUTPUT_DEVICE = "remember_per_usb_device"
    private const val KEY_PREFER_USB_HARDWARE_VOLUME = "prefer_usb_hardware_volume"
    private const val KEY_DEVICE_PROFILES_MAP = "device_profiles_map"
    private const val KEY_ACTIVE_OPRA_HEADPHONE_A = "active_opra_headphone_a"
    private const val KEY_ACTIVE_OPRA_HEADPHONE_B = "active_opra_headphone_b"
    private const val KEY_CATALOG_SOURCE = "eq_catalog_source"
    private const val KEY_SQUIG_TARGET_CURVE = "eq_squig_target_curve"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    private var prefs: SharedPreferences? = null

    private val memoryStore = ConcurrentHashMap<String, Any>()

    fun init(context: Context) {
        if (prefs == null) {
            synchronized(this) {
                if (prefs == null) {
                    prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                }
            }
        }
    }

    internal fun resetForTesting() {
        synchronized(this) {
            prefs?.edit()?.clear()?.commit()
            prefs = null
            memoryStore.clear()
        }
    }

    fun getEqEnabled(): Boolean = getBoolean(KEY_EQ_ENABLED, false)
    fun setEqEnabled(enabled: Boolean) = putBoolean(KEY_EQ_ENABLED, enabled)

    fun getEqMode(): EqMode {
        val raw = getString(KEY_EQ_MODE) ?: return EqMode.MANUAL
        return EqMode.entries.firstOrNull { it.name == raw } ?: EqMode.MANUAL
    }

    fun setEqMode(mode: EqMode) {
        putString(KEY_EQ_MODE, mode.name)
    }

    fun getManualEqStyle(): ManualEqStyle {
        val raw = getString(KEY_MANUAL_EQ_STYLE)
        if (raw != null) {
            return ManualEqStyle.entries.firstOrNull { it.name == raw } ?: ManualEqStyle.GRAPHIC
        }
        return if (getManualBands().isNotEmpty()) {
            ManualEqStyle.PARAMETRIC
        } else {
            ManualEqStyle.GRAPHIC
        }
    }

    fun setManualEqStyle(style: ManualEqStyle) {
        putString(KEY_MANUAL_EQ_STYLE, style.name)
    }

    fun getManualBands(): List<EqBand> {
        val raw = getString(KEY_MANUAL_BANDS) ?: return emptyList()
        return runCatching { json.decodeFromString<List<EqBand>>(raw) }.getOrDefault(emptyList())
    }

    fun setManualBands(bands: List<EqBand>) {
        putString(KEY_MANUAL_BANDS, json.encodeToString(bands))
    }

    fun getGraphicEqGainsDb(): List<Double> {
        val raw = getString(KEY_GRAPHIC_EQ_GAINS_DB) ?: return GraphicEqDefaults.FLAT_GAINS
        val decoded = runCatching { json.decodeFromString<List<Double>>(raw) }
            .getOrDefault(GraphicEqDefaults.FLAT_GAINS)
        return GraphicEqDefaults.normalizeGains(decoded)
    }

    fun setGraphicEqGainsDb(gains: List<Double>) {
        putString(KEY_GRAPHIC_EQ_GAINS_DB, json.encodeToString(GraphicEqDefaults.normalizeGains(gains)))
    }

    fun getAutoPreampEnabled(): Boolean = getBoolean(KEY_AUTO_PREAMP_ENABLED, true)
    fun setAutoPreampEnabled(enabled: Boolean) = putBoolean(KEY_AUTO_PREAMP_ENABLED, enabled)

    fun getManualPreampDb(): Double = getString(KEY_MANUAL_PREAMP_DB)?.toDoubleOrNull() ?: 0.0
    fun setManualPreampDb(preampDb: Double) = putString(KEY_MANUAL_PREAMP_DB, preampDb.toString())

    fun getPreampOffsetDb(): Double = getString(KEY_PREAMP_OFFSET_DB)?.toDoubleOrNull() ?: 0.0
    fun setPreampOffsetDb(offsetDb: Double) = putString(KEY_PREAMP_OFFSET_DB, offsetDb.toString())

    fun getUserPresets(): List<UserEqPreset> {
        val raw = getString(KEY_USER_PRESETS) ?: return emptyList()
        return runCatching { json.decodeFromString<List<UserEqPreset>>(raw) }.getOrDefault(emptyList())
    }

    fun setUserPresets(presets: List<UserEqPreset>) {
        putString(KEY_USER_PRESETS, json.encodeToString(presets))
    }

    fun getRememberPerOutputDevice(): Boolean = getBoolean(KEY_REMEMBER_PER_OUTPUT_DEVICE, true)
    fun setRememberPerOutputDevice(enabled: Boolean) = putBoolean(KEY_REMEMBER_PER_OUTPUT_DEVICE, enabled)

    fun getRememberPerUsbDevice(): Boolean = getRememberPerOutputDevice()
    fun setRememberPerUsbDevice(enabled: Boolean) = setRememberPerOutputDevice(enabled)

    /** Default false: use smooth software volume unless user enables DAC hardware volume preference. */
    fun getPreferUsbHardwareVolume(): Boolean = getBoolean(KEY_PREFER_USB_HARDWARE_VOLUME, false)
    fun setPreferUsbHardwareVolume(enabled: Boolean) = putBoolean(KEY_PREFER_USB_HARDWARE_VOLUME, enabled)

    fun getCatalogSource(): EqCatalogSource {
        val raw = getString(KEY_CATALOG_SOURCE) ?: return EqCatalogSource.SQUIGLINK
        return EqCatalogSource.entries.firstOrNull { it.name == raw } ?: EqCatalogSource.SQUIGLINK
    }

    fun setCatalogSource(source: EqCatalogSource) {
        putString(KEY_CATALOG_SOURCE, source.name)
    }

    fun getSquigTargetCurve(): SquigTargetCurve {
        val raw = getString(KEY_SQUIG_TARGET_CURVE) ?: return SquigTargetCurve.AUTO
        return SquigTargetCurve.entries.firstOrNull { it.name == raw } ?: SquigTargetCurve.AUTO
    }

    fun setSquigTargetCurve(target: SquigTargetCurve) {
        putString(KEY_SQUIG_TARGET_CURVE, target.name)
    }

    fun getDeviceProfilesMap(): Map<String, AudioDeviceEqProfile> {
        val raw = getString(KEY_DEVICE_PROFILES_MAP) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, AudioDeviceEqProfile>>(raw) }
            .getOrDefault(emptyMap())
    }

    fun setDeviceProfilesMap(map: Map<String, AudioDeviceEqProfile>) {
        putString(KEY_DEVICE_PROFILES_MAP, json.encodeToString(map))
    }

    fun saveDeviceProfile(deviceKey: String, profile: AudioDeviceEqProfile) {
        if (deviceKey.isBlank()) return
        val updated = getDeviceProfilesMap().toMutableMap()
        val sanitized = if (profile.mode == EqMode.MANUAL) {
            profile.copy(activeOpraHeadphoneA = null, activeOpraHeadphoneB = null)
        } else {
            profile
        }
        updated[deviceKey] = sanitized
        setDeviceProfilesMap(updated)
    }

    fun getDeviceProfile(deviceKey: String): AudioDeviceEqProfile? {
        if (deviceKey.isBlank()) return null
        return getDeviceProfilesMap()[deviceKey]
    }

    fun removeDeviceProfile(deviceKey: String) {
        if (deviceKey.isBlank()) return
        val updated = getDeviceProfilesMap().toMutableMap()
        if (updated.remove(deviceKey) != null) {
            setDeviceProfilesMap(updated)
        }
    }

    fun getActiveOpraHeadphoneA(): OpraHeadphonePreset? {
        val raw = getString(KEY_ACTIVE_OPRA_HEADPHONE_A) ?: return null
        return runCatching { json.decodeFromString<OpraHeadphonePreset>(raw) }.getOrNull()
    }

    fun setActiveOpraHeadphoneA(preset: OpraHeadphonePreset?) {
        if (preset == null) {
            removeKey(KEY_ACTIVE_OPRA_HEADPHONE_A)
        } else {
            putString(KEY_ACTIVE_OPRA_HEADPHONE_A, json.encodeToString(preset))
        }
    }

    fun getActiveOpraHeadphoneB(): OpraHeadphonePreset? {
        val raw = getString(KEY_ACTIVE_OPRA_HEADPHONE_B) ?: return null
        return runCatching { json.decodeFromString<OpraHeadphonePreset>(raw) }.getOrNull()
    }

    fun setActiveOpraHeadphoneB(preset: OpraHeadphonePreset?) {
        if (preset == null) {
            removeKey(KEY_ACTIVE_OPRA_HEADPHONE_B)
        } else {
            putString(KEY_ACTIVE_OPRA_HEADPHONE_B, json.encodeToString(preset))
        }
    }

    /**
     * Immediately removes cached active OPRA preset(s) from local storage so unused
     * OPRA data is never retained locally.
     */
    fun clearActiveOpraCache() {
        val sp = prefs
        if (sp != null) {
            sp.edit()
                .remove(KEY_ACTIVE_OPRA_HEADPHONE_A)
                .remove(KEY_ACTIVE_OPRA_HEADPHONE_B)
                .apply()
        } else {
            memoryStore.remove(KEY_ACTIVE_OPRA_HEADPHONE_A)
            memoryStore.remove(KEY_ACTIVE_OPRA_HEADPHONE_B)
        }
    }

    internal fun hasAnyActiveOpraCacheEntry(): Boolean {
        val sp = prefs
        return if (sp != null) {
            sp.contains(KEY_ACTIVE_OPRA_HEADPHONE_A) || sp.contains(KEY_ACTIVE_OPRA_HEADPHONE_B)
        } else {
            memoryStore.containsKey(KEY_ACTIVE_OPRA_HEADPHONE_A) ||
                memoryStore.containsKey(KEY_ACTIVE_OPRA_HEADPHONE_B)
        }
    }

    private fun getBoolean(key: String, default: Boolean): Boolean {
        val sp = prefs
        return if (sp != null) sp.getBoolean(key, default) else (memoryStore[key] as? Boolean ?: default)
    }

    private fun putBoolean(key: String, value: Boolean) {
        val sp = prefs
        if (sp != null) sp.edit().putBoolean(key, value).apply() else memoryStore[key] = value
    }

    private fun getString(key: String): String? {
        val sp = prefs
        return if (sp != null) sp.getString(key, null) else (memoryStore[key] as? String)
    }

    private fun putString(key: String, value: String) {
        val sp = prefs
        if (sp != null) sp.edit().putString(key, value).apply() else memoryStore[key] = value
    }

    private fun removeKey(key: String) {
        val sp = prefs
        if (sp != null) sp.edit().remove(key).apply() else memoryStore.remove(key)
    }
}
