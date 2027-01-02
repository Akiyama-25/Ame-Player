package Akari.NCM.player.core.eq

import Akari.NCM.player.core.UsbDeviceDetails
import android.media.AudioDeviceInfo
import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
enum class AudioOutputDeviceType {
    USB_AUDIO,
    BLUETOOTH,
    WIRED_HEADSET,
    LINE_OUT,
    HDMI,
    BUILTIN_SPEAKER,
    OTHER
}

@Immutable
data class AudioOutputDevice(
    val key: String,
    val displayName: String,
    val type: AudioOutputDeviceType
) {
    companion object {
        val BUILTIN_SPEAKER = AudioOutputDevice(
            key = "builtin_speaker",
            displayName = "本机扬声器",
            type = AudioOutputDeviceType.BUILTIN_SPEAKER
        )
    }
}

/**
 * Platform-neutral snapshot of an Android [AudioDeviceInfo] output endpoint so device
 * classification and routing priority can be verified in pure JVM unit tests.
 */
data class RawAudioOutputDescriptor(
    val androidDeviceType: Int,
    val productName: String?,
    val address: String? = null
)

object AudioOutputDeviceResolver {

    // API 31+ / 33+ AudioDeviceInfo type constants kept as literals for minSdk 26 compatibility
    private const val TYPE_BLE_HEADSET = 26
    private const val TYPE_BLE_SPEAKER = 27
    private const val TYPE_HDMI_EARC = 29
    private const val TYPE_BLE_BROADCAST = 30
    private const val TYPE_DOCK_ANALOG = 31

    private val DUMMY_MAC_ADDRESSES = setOf(
        "00:00:00:00:00:00",
        "02:00:00:00:00:00"
    )

    fun formatUsbVidPidKey(details: UsbDeviceDetails?): String? {
        if (details == null || (details.vendorId <= 0 && details.productId <= 0)) return null
        return String.format(Locale.US, "%04X:%04X", details.vendorId, details.productId)
    }

    fun isMediaOutputType(androidDeviceType: Int): Boolean = classifyType(androidDeviceType) != null

    fun classifyType(androidDeviceType: Int): AudioOutputDeviceType? = when (androidDeviceType) {
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> AudioOutputDeviceType.USB_AUDIO

        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_HEARING_AID,
        TYPE_BLE_HEADSET,
        TYPE_BLE_SPEAKER,
        TYPE_BLE_BROADCAST -> AudioOutputDeviceType.BLUETOOTH

        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> AudioOutputDeviceType.WIRED_HEADSET

        AudioDeviceInfo.TYPE_LINE_ANALOG,
        AudioDeviceInfo.TYPE_LINE_DIGITAL,
        AudioDeviceInfo.TYPE_AUX_LINE -> AudioOutputDeviceType.LINE_OUT

        AudioDeviceInfo.TYPE_HDMI,
        AudioDeviceInfo.TYPE_HDMI_ARC,
        TYPE_HDMI_EARC,
        AudioDeviceInfo.TYPE_DOCK,
        TYPE_DOCK_ANALOG -> AudioOutputDeviceType.HDMI

        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> AudioOutputDeviceType.BUILTIN_SPEAKER

        // Explicitly ignore call/capture/virtual routes (e.g. TYPE_BLUETOOTH_SCO, TYPE_BUILTIN_EARPIECE,
        // TYPE_TELEPHONY, TYPE_REMOTE_SUBMIX, TYPE_FM) so BT SCO bursts don't thrash AutoEQ.
        else -> null
    }

    fun resolveActiveOutputDevice(
        routedOutputs: List<RawAudioOutputDescriptor>,
        allOutputs: List<RawAudioOutputDescriptor>,
        usbDeviceDetails: UsbDeviceDetails? = null,
        isUsbExclusiveActive: Boolean = false,
        connectedUsbDeviceName: String? = null,
        deviceModelName: String? = null
    ): AudioOutputDevice {
        // 1. When USB Exclusive mode is actively claimed, audio is forced directly to the USB DAC.
        if (isUsbExclusiveActive && (usbDeviceDetails != null || !connectedUsbDeviceName.isNullOrBlank())) {
            return buildUsbDevice(
                raw = null,
                usbDeviceDetails = usbDeviceDetails,
                connectedUsbDeviceName = connectedUsbDeviceName,
                deviceModelName = deviceModelName
            )
        }

        // 2. Prefer Android's actual media routing list (API 33+ getAudioDevicesForAttributes)
        val validRouted = routedOutputs.filter { isMediaOutputType(it.androidDeviceType) }
        if (validRouted.isNotEmpty()) {
            // If Android reports both an external device and speaker, prefer the first external route
            val chosen = validRouted.firstOrNull {
                classifyType(it.androidDeviceType) != AudioOutputDeviceType.BUILTIN_SPEAKER
            } ?: validRouted.first()
            return toOutputDevice(chosen, usbDeviceDetails, connectedUsbDeviceName, deviceModelName)
        }

        // 3. Fallback for API 26-32 or empty routed list: pick highest-priority connected media output
        val validAll = allOutputs.filter { isMediaOutputType(it.androidDeviceType) }
        if (validAll.isNotEmpty()) {
            val chosen = validAll.minByOrNull { priorityRank(classifyType(it.androidDeviceType)) }
                ?: validAll.first()
            return toOutputDevice(chosen, usbDeviceDetails, connectedUsbDeviceName, deviceModelName)
        }

        // 4. If USB audio is still reported by UsbAudioManager even without AudioDeviceInfo match
        if (usbDeviceDetails != null || !connectedUsbDeviceName.isNullOrBlank()) {
            return buildUsbDevice(
                raw = null,
                usbDeviceDetails = usbDeviceDetails,
                connectedUsbDeviceName = connectedUsbDeviceName,
                deviceModelName = deviceModelName
            )
        }

        return AudioOutputDevice.BUILTIN_SPEAKER
    }

    private fun priorityRank(type: AudioOutputDeviceType?): Int = when (type) {
        AudioOutputDeviceType.USB_AUDIO -> 0
        AudioOutputDeviceType.WIRED_HEADSET -> 1
        AudioOutputDeviceType.BLUETOOTH -> 2
        AudioOutputDeviceType.LINE_OUT -> 3
        AudioOutputDeviceType.HDMI -> 4
        AudioOutputDeviceType.BUILTIN_SPEAKER -> 5
        AudioOutputDeviceType.OTHER, null -> 6
    }

    private fun toOutputDevice(
        raw: RawAudioOutputDescriptor,
        usbDeviceDetails: UsbDeviceDetails?,
        connectedUsbDeviceName: String?,
        deviceModelName: String?
    ): AudioOutputDevice {
        val type = classifyType(raw.androidDeviceType) ?: AudioOutputDeviceType.BUILTIN_SPEAKER
        return when (type) {
            AudioOutputDeviceType.USB_AUDIO -> buildUsbDevice(
                raw = raw,
                usbDeviceDetails = usbDeviceDetails,
                connectedUsbDeviceName = connectedUsbDeviceName,
                deviceModelName = deviceModelName
            )

            AudioOutputDeviceType.BLUETOOTH -> {
                val cleanedName = cleanExternalName(raw.productName, deviceModelName)
                val normalizedName = cleanedName?.let { normalizeKeySegment(it) }?.takeIf { it.isNotEmpty() }
                val normalizedAddress = raw.address
                    ?.trim()
                    ?.lowercase(Locale.ROOT)
                    ?.takeIf { it.isNotEmpty() && it !in DUMMY_MAC_ADDRESSES }
                    ?.let { normalizeKeySegment(it) }
                    ?.takeIf { it.isNotEmpty() }
                val key = when {
                    normalizedName != null -> "bt:$normalizedName"
                    normalizedAddress != null -> "bt:$normalizedAddress"
                    else -> "bt:generic"
                }
                AudioOutputDevice(
                    key = key,
                    displayName = cleanedName ?: "蓝牙音频设备",
                    type = AudioOutputDeviceType.BLUETOOTH
                )
            }

            AudioOutputDeviceType.WIRED_HEADSET -> AudioOutputDevice(
                key = "wired_headset",
                displayName = "有线耳机",
                type = AudioOutputDeviceType.WIRED_HEADSET
            )

            AudioOutputDeviceType.LINE_OUT -> AudioOutputDevice(
                key = "line_out",
                displayName = "线路输出",
                type = AudioOutputDeviceType.LINE_OUT
            )

            AudioOutputDeviceType.HDMI -> {
                val cleanedName = cleanExternalName(raw.productName, deviceModelName)
                val normalizedName = cleanedName?.let { normalizeKeySegment(it) }?.takeIf { it.isNotEmpty() }
                AudioOutputDevice(
                    key = if (normalizedName != null) "hdmi:$normalizedName" else "hdmi",
                    displayName = cleanedName ?: "HDMI / 外接音频",
                    type = AudioOutputDeviceType.HDMI
                )
            }

            AudioOutputDeviceType.BUILTIN_SPEAKER -> AudioOutputDevice.BUILTIN_SPEAKER

            AudioOutputDeviceType.OTHER -> AudioOutputDevice.BUILTIN_SPEAKER
        }
    }

    private fun buildUsbDevice(
        raw: RawAudioOutputDescriptor?,
        usbDeviceDetails: UsbDeviceDetails?,
        connectedUsbDeviceName: String?,
        deviceModelName: String?
    ): AudioOutputDevice {
        val vidPidKey = formatUsbVidPidKey(usbDeviceDetails)
        val displayName = usbDeviceDetails?.productName?.trim()?.takeIf { it.isNotEmpty() }
            ?: cleanExternalName(raw?.productName, deviceModelName)
            ?: connectedUsbDeviceName?.trim()?.takeIf { it.isNotEmpty() }
            ?: "USB 音频设备"
        val key = vidPidKey ?: run {
            val seg = normalizeKeySegment(displayName)
            if (seg.isNotEmpty()) "usb:$seg" else "usb:generic"
        }
        return AudioOutputDevice(
            key = key,
            displayName = displayName,
            type = AudioOutputDeviceType.USB_AUDIO
        )
    }

    private fun cleanExternalName(rawName: String?, deviceModelName: String?): String? {
        val trimmed = rawName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (trimmed.equals("USB Audio", ignoreCase = true)) return null
        val model = deviceModelName?.trim()
        if (!model.isNullOrEmpty() && trimmed.equals(model, ignoreCase = true)) return null
        return trimmed
    }

    internal fun normalizeKeySegment(value: String): String {
        val sb = StringBuilder(value.length)
        var lastUnderscore = false
        for (ch in value.trim().lowercase(Locale.ROOT)) {
            if (ch.isLetterOrDigit()) {
                sb.append(ch)
                lastUnderscore = false
            } else if (!lastUnderscore && sb.isNotEmpty()) {
                sb.append('_')
                lastUnderscore = true
            }
        }
        return sb.toString().trim('_')
    }
}

data class AutoEqDeviceSwitchPlan(
    val snapshotPreviousProfile: Pair<String, AudioDeviceEqProfile>? = null,
    val nextState: EqState,
    val restoredFromProfile: Boolean = false,
    val resetToDefaultForUnconfigured: Boolean = false,
    val shouldClearOpraCache: Boolean = false
)

object AutoEqDeviceSwitchPlanner {

    fun buildProfile(
        deviceKey: String,
        deviceName: String,
        state: EqState
    ): AudioDeviceEqProfile = AudioDeviceEqProfile(
        deviceKey = deviceKey,
        deviceName = deviceName,
        mode = state.mode,
        manualEqStyle = state.manualEqStyle,
        eqEnabled = state.isEnabled,
        autoPreampEnabled = state.autoPreampEnabled,
        manualPreampDb = state.manualPreampDb,
        preampOffsetDb = state.preampOffsetDb,
        manualBands = state.manualBands,
        graphicEqGainsDb = GraphicEqDefaults.normalizeGains(state.graphicEqGainsDb),
        activeOpraHeadphoneA = if (state.mode != EqMode.MANUAL) state.selectedHeadphoneA else null,
        activeOpraHeadphoneB = if (state.mode == EqMode.HEADPHONE_MATCH) state.selectedHeadphoneB else null
    )

    fun planDeviceSwitch(
        currentState: EqState,
        previousDeviceKey: String?,
        newDevice: AudioOutputDevice,
        previousDeviceHasSavedProfile: Boolean,
        savedProfileForNewDevice: AudioDeviceEqProfile?
    ): AutoEqDeviceSwitchPlan {
        val updatedMeta = currentState.copy(
            activeOutputDeviceKey = newDevice.key,
            activeOutputDeviceName = newDevice.displayName,
            activeOutputDeviceType = newDevice.type
        )

        if (!currentState.rememberPerOutputDevice) {
            return AutoEqDeviceSwitchPlan(nextState = updatedMeta)
        }

        if (previousDeviceKey == newDevice.key) {
            return AutoEqDeviceSwitchPlan(nextState = updatedMeta)
        }

        // Initial startup bind (previousDeviceKey == null):
        // Restore saved profile if one exists; otherwise preserve current global EQ state
        // so users upgrading or opening the app for the first time don't lose active EQ.
        if (previousDeviceKey == null) {
            if (savedProfileForNewDevice != null) {
                val restoredMode = savedProfileForNewDevice.mode
                return AutoEqDeviceSwitchPlan(
                    nextState = updatedMeta.copy(
                        isEnabled = savedProfileForNewDevice.eqEnabled,
                        mode = restoredMode,
                        manualEqStyle = savedProfileForNewDevice.manualEqStyle,
                        autoPreampEnabled = savedProfileForNewDevice.autoPreampEnabled,
                        manualPreampDb = savedProfileForNewDevice.manualPreampDb,
                        preampOffsetDb = savedProfileForNewDevice.preampOffsetDb,
                        manualBands = savedProfileForNewDevice.manualBands,
                        graphicEqGainsDb = GraphicEqDefaults.normalizeGains(savedProfileForNewDevice.graphicEqGainsDb),
                        selectedHeadphoneA = if (restoredMode != EqMode.MANUAL) savedProfileForNewDevice.activeOpraHeadphoneA else null,
                        selectedHeadphoneB = if (restoredMode == EqMode.HEADPHONE_MATCH) savedProfileForNewDevice.activeOpraHeadphoneB else null
                    ),
                    restoredFromProfile = true,
                    shouldClearOpraCache = restoredMode == EqMode.MANUAL
                )
            }
            return AutoEqDeviceSwitchPlan(nextState = updatedMeta)
        }

        // Runtime output device switch (previousDeviceKey != newDevice.key):
        // Snapshot the outgoing device's EQ if it hadn't been saved yet so switching back restores it.
        val snapshot = if (!previousDeviceHasSavedProfile && hasMeaningfulEqConfiguration(currentState)) {
            previousDeviceKey to buildProfile(
                deviceKey = previousDeviceKey,
                deviceName = currentState.activeOutputDeviceName.orEmpty(),
                state = currentState
            )
        } else {
            null
        }

        if (savedProfileForNewDevice != null) {
            val restoredMode = savedProfileForNewDevice.mode
            return AutoEqDeviceSwitchPlan(
                snapshotPreviousProfile = snapshot,
                nextState = updatedMeta.copy(
                    isEnabled = savedProfileForNewDevice.eqEnabled,
                    mode = restoredMode,
                    manualEqStyle = savedProfileForNewDevice.manualEqStyle,
                    autoPreampEnabled = savedProfileForNewDevice.autoPreampEnabled,
                    manualPreampDb = savedProfileForNewDevice.manualPreampDb,
                    preampOffsetDb = savedProfileForNewDevice.preampOffsetDb,
                    manualBands = savedProfileForNewDevice.manualBands,
                    graphicEqGainsDb = GraphicEqDefaults.normalizeGains(savedProfileForNewDevice.graphicEqGainsDb),
                    selectedHeadphoneA = if (restoredMode != EqMode.MANUAL) savedProfileForNewDevice.activeOpraHeadphoneA else null,
                    selectedHeadphoneB = if (restoredMode == EqMode.HEADPHONE_MATCH) savedProfileForNewDevice.activeOpraHeadphoneB else null
                ),
                restoredFromProfile = true,
                shouldClearOpraCache = restoredMode == EqMode.MANUAL
            )
        }

        // Switching to a device without any saved profile yet: start neutral & disabled so the
        // previous headphone's AutoEQ never bleeds onto another headphone or built-in speaker.
        return AutoEqDeviceSwitchPlan(
            snapshotPreviousProfile = snapshot,
            nextState = updatedMeta.copy(
                isEnabled = false,
                mode = EqMode.MANUAL,
                manualEqStyle = ManualEqStyle.GRAPHIC,
                autoPreampEnabled = true,
                manualPreampDb = 0.0,
                preampOffsetDb = 0.0,
                manualBands = emptyList(),
                graphicEqGainsDb = GraphicEqDefaults.FLAT_GAINS,
                selectedHeadphoneA = null,
                selectedHeadphoneB = null
            ),
            resetToDefaultForUnconfigured = true,
            shouldClearOpraCache = true
        )
    }

    private fun hasMeaningfulEqConfiguration(state: EqState): Boolean {
        return state.isEnabled ||
            state.manualBands.isNotEmpty() ||
            GraphicEqDefaults.hasAnyBoostOrCut(state.graphicEqGainsDb) ||
            state.selectedHeadphoneA != null ||
            state.selectedHeadphoneB != null
    }
}
