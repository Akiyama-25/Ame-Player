package Akari.NCM.player.data

import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.UsbDeviceDetails
import Akari.NCM.player.core.eq.AudioOutputDevice
import Akari.NCM.player.core.eq.AudioOutputDeviceResolver
import Akari.NCM.player.core.eq.RawAudioOutputDescriptor
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRouter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UsbAudioManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "AME_USB_AUDIO"
        private const val ACTION_USB_PERMISSION = "Akari.NCM.player.USB_PERMISSION"
        private const val ACTION_A2DP_ACTIVE_DEVICE_CHANGED =
            "android.bluetooth.a2dp.profile.action.ACTIVE_DEVICE_CHANGED"
        private const val ACTION_A2DP_CONNECTION_STATE_CHANGED =
            "android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED"
        private const val ACTION_LE_AUDIO_ACTIVE_DEVICE_CHANGED =
            "android.bluetooth.action.LE_AUDIO_ACTIVE_DEVICE_CHANGED"
        private const val ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED =
            "android.bluetooth.action.LE_AUDIO_CONNECTION_STATE_CHANGED"

        private val MUSIC_AUDIO_ATTRIBUTES: AudioAttributes by lazy {
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        }
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _isExclusiveModeEnabled = MutableStateFlow(ThemePrefs.usbExclusiveMode)
    val isExclusiveModeEnabled: StateFlow<Boolean> = _isExclusiveModeEnabled.asStateFlow()

    private val _connectedUsbDevice = MutableStateFlow<AudioDeviceInfo?>(null)
    val connectedUsbDevice: StateFlow<AudioDeviceInfo?> = _connectedUsbDevice.asStateFlow()

    private val _connectedUsbDeviceName = MutableStateFlow<String?>(null)
    val connectedUsbDeviceName: StateFlow<String?> = _connectedUsbDeviceName.asStateFlow()

    private val _uacVersion = MutableStateFlow<String?>("未连接")
    val uacVersion: StateFlow<String?> = _uacVersion.asStateFlow()

    private val _usbDeviceDetails = MutableStateFlow<UsbDeviceDetails?>(null)
    val usbDeviceDetails: StateFlow<UsbDeviceDetails?> = _usbDeviceDetails.asStateFlow()

    private val _activeOutputDevice = MutableStateFlow(AudioOutputDevice.BUILTIN_SPEAKER)
    val activeOutputDevice: StateFlow<AudioOutputDevice> = _activeOutputDevice.asStateFlow()

    private var isReceiverRegistered = false
    private var lastDetectedDeviceKey: String? = null
    private var awaitingPermissionFromUserToggle = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action
            AppLogger.i(TAG, "USB Broadcast received action: $action")
            when (action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val attachedDevice = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                    }
                    if (attachedDevice == null || !usbManager.hasPermission(attachedDevice)) {
                        resetExclusiveSwitchIfUnauthorized("USB device attached without permission")
                    }
                    scanUsbAudioDevices()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    resetExclusiveSwitch("USB device detached")
                    scanUsbAudioDevices()
                }
                ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                    }
                    awaitingPermissionFromUserToggle = false
                    AppLogger.i(TAG, "USB permission broadcast result for device ${device?.deviceName}: granted=$granted")
                    scanUsbAudioDevices()
                }
            }
        }
    }

    private val audioRouteReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            AppLogger.i(TAG, "Audio route broadcast received: $action")
            refreshActiveOutputDevice()
        }
    }

    @Suppress("DEPRECATION")
    private val mediaRouterCallback = object : MediaRouter.SimpleCallback() {
        override fun onRouteSelected(router: MediaRouter?, type: Int, info: MediaRouter.RouteInfo?) {
            refreshActiveOutputDevice()
        }

        override fun onRouteUnselected(router: MediaRouter?, type: Int, info: MediaRouter.RouteInfo?) {
            refreshActiveOutputDevice()
        }

        override fun onRouteAdded(router: MediaRouter?, info: MediaRouter.RouteInfo?) {
            refreshActiveOutputDevice()
        }

        override fun onRouteRemoved(router: MediaRouter?, info: MediaRouter.RouteInfo?) {
            refreshActiveOutputDevice()
        }

        override fun onRouteChanged(router: MediaRouter?, info: MediaRouter.RouteInfo?) {
            refreshActiveOutputDevice()
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            val summary = addedDevices?.joinToString { "${it.type}:${it.productName}" }.orEmpty()
            AppLogger.i(TAG, "AudioDeviceCallback: output device added (${addedDevices?.size ?: 0} devices: [$summary])")
            scanUsbAudioDevices()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            val summary = removedDevices?.joinToString { "${it.type}:${it.productName}" }.orEmpty()
            AppLogger.i(TAG, "AudioDeviceCallback: output device removed (${removedDevices?.size ?: 0} devices: [$summary])")
            scanUsbAudioDevices()
        }
    }

    init {
        val initialDevice = scanUsbAudioDevices(isInitialScan = true)
        val initialDetails = _usbDeviceDetails.value
        if (initialDevice == null || initialDetails?.hasPermission != true) {
            if (_isExclusiveModeEnabled.value) {
                resetExclusiveSwitch("Initial startup without authorized USB DAC")
            }
        }
        refreshActiveOutputDevice()
        registerListeners()
    }

    private fun resetExclusiveSwitch(reason: String) {
        awaitingPermissionFromUserToggle = false
        if (_isExclusiveModeEnabled.value || ThemePrefs.usbExclusiveMode) {
            AppLogger.i(TAG, "Resetting USB Exclusive switch to OFF ($reason)")
        }
        ThemePrefs.usbExclusiveMode = false
        _isExclusiveModeEnabled.value = false
        _usbDeviceDetails.value = _usbDeviceDetails.value?.copy(isExclusiveClaimed = false)
    }

    private fun resetExclusiveSwitchIfUnauthorized(reason: String) {
        if (!awaitingPermissionFromUserToggle) {
            resetExclusiveSwitch(reason)
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun registerListeners() {
        try {
            val filter = IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
                addAction(ACTION_USB_PERMISSION)
            }
            val routeFilter = IntentFilter().apply {
                addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
                addAction(Intent.ACTION_HEADSET_PLUG)
                addAction(ACTION_A2DP_ACTIVE_DEVICE_CHANGED)
                addAction(ACTION_A2DP_CONNECTION_STATE_CHANGED)
                addAction(ACTION_LE_AUDIO_ACTIVE_DEVICE_CHANGED)
                addAction(ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                context.registerReceiver(audioRouteReceiver, routeFilter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(usbReceiver, filter)
                context.registerReceiver(audioRouteReceiver, routeFilter)
            }
            audioManager.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
            mainHandler.post {
                runCatching {
                    @Suppress("DEPRECATION")
                    val router = context.getSystemService(Context.MEDIA_ROUTER_SERVICE) as? MediaRouter
                    @Suppress("DEPRECATION")
                    router?.addCallback(
                        MediaRouter.ROUTE_TYPE_LIVE_AUDIO,
                        mediaRouterCallback,
                        MediaRouter.CALLBACK_FLAG_UNFILTERED_EVENTS
                    )
                }.onFailure { e ->
                    AppLogger.w(TAG, "Non-fatal: MediaRouter callback registration failed: ${e.message}")
                }
            }
            isReceiverRegistered = true
            AppLogger.i(TAG, "Registered USB audio broadcast, audio route, MediaRouter, and AudioDeviceCallback listeners")
        } catch (e: Exception) {
            AppLogger.e(TAG, "Failed to register USB audio listeners: ${e.message}", e)
        }
    }

    private fun AudioDeviceInfo.toRawDescriptor(): RawAudioOutputDescriptor {
        val addr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { address }.getOrNull()
        } else {
            null
        }
        return RawAudioOutputDescriptor(
            androidDeviceType = type,
            productName = productName?.toString(),
            address = addr
        )
    }

    fun refreshActiveOutputDevice(): AudioOutputDevice {
        val routedOutputs: List<RawAudioOutputDescriptor> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                audioManager.getAudioDevicesForAttributes(MUSIC_AUDIO_ATTRIBUTES)
                    .map { it.toRawDescriptor() }
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val allOutputs: List<RawAudioOutputDescriptor> = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .map { it.toRawDescriptor() }
        }.getOrDefault(emptyList())

        val details = _usbDeviceDetails.value
        val isExclusiveActive = _isExclusiveModeEnabled.value && (details?.hasPermission == true)
        val resolved = AudioOutputDeviceResolver.resolveActiveOutputDevice(
            routedOutputs = routedOutputs,
            allOutputs = allOutputs,
            usbDeviceDetails = details,
            isUsbExclusiveActive = isExclusiveActive,
            connectedUsbDeviceName = _connectedUsbDeviceName.value,
            deviceModelName = Build.MODEL
        )
        val previous = _activeOutputDevice.value
        if (previous != resolved) {
            _activeOutputDevice.value = resolved
            AppLogger.i(
                TAG,
                "Active audio output device changed: ${previous.key} ('${previous.displayName}') -> ${resolved.key} ('${resolved.displayName}', type=${resolved.type})"
            )
        }
        return resolved
    }

    fun scanUsbAudioDevices(isInitialScan: Boolean = false): AudioDeviceInfo? {
        val outputDevices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val usbAudioDevice = outputDevices.firstOrNull { device ->
            device.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                    device.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    device.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
        }

        _connectedUsbDevice.value = usbAudioDevice
        _connectedUsbDeviceName.value = usbAudioDevice?.let { getDeviceDisplayName(it) }

        val matchingUsbDevice = findMatchingUsbDevice(usbAudioDevice)
        val currentDeviceKey: String? = when {
            matchingUsbDevice != null -> "${matchingUsbDevice.vendorId}:${matchingUsbDevice.productId}:${matchingUsbDevice.deviceName}"
            usbAudioDevice != null -> "audio_only:${getDeviceDisplayName(usbAudioDevice)}"
            else -> null
        }

        val isDeviceChangedOrNewlyAttached = currentDeviceKey != null && currentDeviceKey != lastDetectedDeviceKey

        if (matchingUsbDevice != null) {
            val hasPerm = usbManager.hasPermission(matchingUsbDevice)
            if ((isInitialScan || isDeviceChangedOrNewlyAttached) && !hasPerm && !awaitingPermissionFromUserToggle) {
                resetExclusiveSwitch("USB device connected without permission ($currentDeviceKey)")
            }
            lastDetectedDeviceKey = currentDeviceKey
            val detectedUac = detectUacVersion(matchingUsbDevice, hasPerm)
            if (detectedUac == "UAC 3.0") {
                if (_isExclusiveModeEnabled.value) {
                    resetExclusiveSwitch("UAC 3.0 device connected ($currentDeviceKey)")
                }
                if (isInitialScan || isDeviceChangedOrNewlyAttached) {
                    showUac3UnsupportedToast(matchingUsbDevice.productName ?: _connectedUsbDeviceName.value)
                }
            }
            val isClaimed = _isExclusiveModeEnabled.value && hasPerm && detectedUac != "UAC 3.0"

            _uacVersion.value = detectedUac
            _usbDeviceDetails.value = UsbDeviceDetails(
                deviceName = matchingUsbDevice.deviceName,
                productName = matchingUsbDevice.productName ?: _connectedUsbDeviceName.value ?: "USB DAC",
                manufacturerName = matchingUsbDevice.manufacturerName,
                vendorId = matchingUsbDevice.vendorId,
                productId = matchingUsbDevice.productId,
                uacVersion = detectedUac,
                isExclusiveClaimed = isClaimed,
                hasPermission = hasPerm
            )
            AppLogger.i(
                TAG,
                "Scanned USB Audio: name='${_connectedUsbDeviceName.value}', UAC=$detectedUac, VID:PID=${_usbDeviceDetails.value?.formattedVidPid}, hasPerm=$hasPerm, switchEnabled=${_isExclusiveModeEnabled.value}, isClaimed=$isClaimed"
            )
        } else if (usbAudioDevice != null) {
            if ((isInitialScan || isDeviceChangedOrNewlyAttached) && !awaitingPermissionFromUserToggle) {
                resetExclusiveSwitch("Audio-only USB device connected without UsbDevice permission ($currentDeviceKey)")
            }
            lastDetectedDeviceKey = currentDeviceKey
            _uacVersion.value = "UAC 1.0 / 2.0"
            _usbDeviceDetails.value = UsbDeviceDetails(
                deviceName = "usb_audio",
                productName = _connectedUsbDeviceName.value ?: "USB Audio",
                manufacturerName = null,
                vendorId = 0,
                productId = 0,
                uacVersion = "UAC 1.0 / 2.0",
                isExclusiveClaimed = false,
                hasPermission = false
            )
            AppLogger.i(TAG, "Scanned USB Audio: AudioDeviceInfo detected='${_connectedUsbDeviceName.value}', but UsbDevice not matched in deviceList")
        } else {
            lastDetectedDeviceKey = null
            if (_isExclusiveModeEnabled.value) {
                resetExclusiveSwitch("No USB audio device present")
            }
            _uacVersion.value = "未连接"
            _usbDeviceDetails.value = null
            AppLogger.i(TAG, "No USB audio output device connected")
        }

        refreshActiveOutputDevice()
        return usbAudioDevice
    }

    private fun findMatchingUsbDevice(audioDeviceInfo: AudioDeviceInfo?): UsbDevice? {
        val deviceList = usbManager.deviceList.values
        if (deviceList.isEmpty()) return null

        val audioDevices = deviceList.filter { device ->
            hasAudioInterface(device)
        }
        if (audioDevices.isEmpty()) return null
        if (audioDevices.size == 1) return audioDevices.first()

        if (audioDeviceInfo != null) {
            val targetName = audioDeviceInfo.productName?.toString()?.trim()
            if (!targetName.isNullOrBlank()) {
                val matched = audioDevices.firstOrNull {
                    it.productName?.trim().equals(targetName, ignoreCase = true)
                }
                if (matched != null) return matched
            }
        }

        return audioDevices.firstOrNull()
    }

    private fun hasAudioInterface(device: UsbDevice): Boolean {
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass == UsbConstants.USB_CLASS_AUDIO) {
                return true
            }
        }
        return false
    }

    /**
     * UAC 1.0 / 2.0 / 3.0 detection based on USB Audio Class specification:
     * - UAC 1.0: Interface protocol = 0x00 (IP_VERSION_00_10)
     * - UAC 2.0: Interface protocol = 0x20 (IP_VERSION_02_00)
     * - UAC 3.0: Interface protocol = 0x30 (IP_VERSION_03_00)
     *
     * If USB device permission is available, safely inspects raw descriptors (without claiming
     * interfaces or detaching the Linux kernel snd-usb-audio driver) to confirm bcdADC.
     */
    fun detectUacVersion(usbDevice: UsbDevice, hasPerm: Boolean): String {
        var hasUac2 = false
        var hasUac3 = false
        var hasUac1 = false

        for (i in 0 until usbDevice.interfaceCount) {
            val intf = usbDevice.getInterface(i)
            if (intf.interfaceClass == UsbConstants.USB_CLASS_AUDIO) {
                when (intf.interfaceProtocol) {
                    0x20 -> hasUac2 = true
                    0x30 -> hasUac3 = true
                    0x00 -> hasUac1 = true
                }
            }
        }

        if (hasPerm) {
            var conn: UsbDeviceConnection? = null
            try {
                conn = usbManager.openDevice(usbDevice)
                if (conn != null) {
                    val raw = conn.rawDescriptors
                    if (raw != null && raw.size > 5) {
                        var idx = 0
                        while (idx < raw.size - 4) {
                            val len = raw[idx].toInt() and 0xFF
                            if (len < 2 || idx + len > raw.size) break
                            val type = raw[idx + 1].toInt() and 0xFF
                            // CS_INTERFACE = 0x24, HEADER = 0x01
                            if (type == 0x24 && raw[idx + 2].toInt() and 0xFF == 0x01) {
                                val bcdL = raw[idx + 3].toInt() and 0xFF
                                val bcdH = raw[idx + 4].toInt() and 0xFF
                                if (bcdH == 0x02 && bcdL == 0x00) return "UAC 2.0"
                                if (bcdH == 0x01 && bcdL == 0x00) return "UAC 1.0"
                                if (bcdH == 0x03) return "UAC 3.0"
                            }
                            idx += len
                        }
                    }
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "Non-fatal: could not read raw descriptors: ${e.message}")
            } finally {
                try {
                    conn?.close()
                } catch (ignored: Exception) {}
            }
        }

        return when {
            hasUac2 -> "UAC 2.0"
            hasUac3 -> "UAC 3.0"
            hasUac1 -> "UAC 1.0"
            else -> "UAC 1.0 / 2.0"
        }
    }

    private fun showUac3UnsupportedToast(deviceName: String?) {
        val label = deviceName?.takeIf { it.isNotBlank() } ?: "USB 音频设备"
        AppLogger.w(TAG, "UAC 3.0 device '$label' is not supported by USB exclusive mode; using standard system audio")
        Handler(Looper.getMainLooper()).post {
            runCatching {
                Toast.makeText(
                    context,
                    "检测到 UAC 3.0 设备（$label），暂不支持 USB 独占模式，已使用系统通道",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    fun setExclusiveModeEnabled(enabled: Boolean) {
        if (enabled && _uacVersion.value == "UAC 3.0") {
            ThemePrefs.usbExclusiveMode = false
            _isExclusiveModeEnabled.value = false
            awaitingPermissionFromUserToggle = false
            showUac3UnsupportedToast(_connectedUsbDeviceName.value)
            return
        }
        ThemePrefs.usbExclusiveMode = enabled
        _isExclusiveModeEnabled.value = enabled
        val matchingUsb = findMatchingUsbDevice(_connectedUsbDevice.value)
        val hasPerm = matchingUsb != null && usbManager.hasPermission(matchingUsb)
        awaitingPermissionFromUserToggle = enabled && matchingUsb != null && !hasPerm
        AppLogger.i(
            TAG,
            "Exclusive USB Audio mode toggled: enabled=$enabled, hasMatchingUsb=${matchingUsb != null}, hasPerm=$hasPerm"
        )
        val currentDetails = _usbDeviceDetails.value
        if (currentDetails != null) {
            _usbDeviceDetails.value = currentDetails.copy(
                hasPermission = hasPerm,
                isExclusiveClaimed = enabled && hasPerm
            )
        }
        if (enabled && matchingUsb != null && !hasPerm) {
            requestUsbPermission(matchingUsb)
        }
        refreshActiveOutputDevice()
    }

    fun requestUsbPermissionForCurrentDevice(): Boolean {
        val matchingUsb = findMatchingUsbDevice(_connectedUsbDevice.value) ?: return false
        if (usbManager.hasPermission(matchingUsb)) {
            scanUsbAudioDevices()
            return true
        }
        awaitingPermissionFromUserToggle = _isExclusiveModeEnabled.value
        requestUsbPermission(matchingUsb)
        return true
    }

    fun requestUsbPermission(device: UsbDevice) {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val intent = Intent(ACTION_USB_PERMISSION).apply {
            setPackage(context.packageName)
        }
        val permissionIntent = PendingIntent.getBroadcast(context, 0, intent, flags)
        AppLogger.i(TAG, "Requesting hardware USB permission for: ${device.productName ?: device.deviceName}")
        usbManager.requestPermission(device, permissionIntent)
    }

    fun getDeviceDisplayName(device: AudioDeviceInfo): String {
        val productName = device.productName?.toString()
        if (!productName.isNullOrBlank() && productName != "USB Audio") {
            return productName
        }
        val typeName = when (device.type) {
            AudioDeviceInfo.TYPE_USB_HEADSET -> "USB DAC / 耳麦"
            AudioDeviceInfo.TYPE_USB_DEVICE -> "USB 音频设备"
            AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB 外设音频"
            else -> "USB Audio"
        }
        return typeName
    }
}