package com.decent.usbaudio

import Akari.NCM.player.core.AppLogger
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log

/**
 * Resolved endpoint parameters for a specific alternate setting of the playback interface.
 */
data class UsbAltEndpointInfo(
    val altSetting: Int,
    val endpointOutAddress: Int,
    val endpointFeedbackAddress: Int,
    val maxPacketSize: Int,
    val interval: Int
)

/**
 * Validated hardware volume control range reported by a USB Audio Class Feature Unit.
 */
data class HardwareVolumeRange(
    val minDb: Float,
    val maxDb: Float,
    val resDb: Float,
    val supportsMasterChannel: Boolean,
    val supportsStereoChannels: Boolean
)

/**
 * Pure JVM-testable helpers for UAC 1.0 & 2.0 Q8.8 fixed-point volume dB conversion,
 * UAC 2.0 RANGE payload parsing, sanity validation, and perceptual curve mapping.
 */
object UsbHardwareVolumeHelper {
    const val MIN_VALID_DB = -127f
    const val MAX_VALID_DB = 24f
    const val MIN_VALID_SPAN_DB = 6f
    const val MUTE_THRESHOLD = 0.001f

    fun decodeQ88ToDb(raw: Short): Float = raw.toFloat() / 256.0f

    fun decodeQ88LeToDb(bytes: ByteArray, offset: Int = 0): Float {
        val lo = bytes[offset].toInt() and 0xFF
        val hi = bytes[offset + 1].toInt() and 0xFF
        val raw = ((hi shl 8) or lo).toShort()
        return decodeQ88ToDb(raw)
    }

    fun encodeDbToQ88(db: Float): Short {
        val scaled = kotlin.math.round(db * 256.0f).toInt()
        return scaled.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }

    fun encodeDbToQ88Le(db: Float): ByteArray {
        val raw = encodeDbToQ88(db).toInt()
        return byteArrayOf(
            (raw and 0xFF).toByte(),
            ((raw shr 8) and 0xFF).toByte()
        )
    }

    /**
     * Parse a UAC 2.0 2-byte parameter `RANGE` response:
     * `[wNumSubRanges (u16 LE)] [wMIN (s16 LE), wMAX (s16 LE), wRES (s16 LE)] * N`.
     * Returns `(minDb, maxDb, resDb)` or `null` if malformed/empty.
     */
    fun parseUac2Range(payload: ByteArray, bytesRead: Int = payload.size): Triple<Float, Float, Float>? {
        val available = bytesRead.coerceAtMost(payload.size)
        if (available < 8) return null

        val numSubRanges = (payload[0].toInt() and 0xFF) or
            ((payload[1].toInt() and 0xFF) shl 8)
        if (numSubRanges <= 0) return null

        var minDb = Float.POSITIVE_INFINITY
        var maxDb = Float.NEGATIVE_INFINITY
        var resDb = Float.POSITIVE_INFINITY
        var parsedCount = 0

        for (i in 0 until numSubRanges) {
            val base = 2 + i * 6
            if (base + 6 > available) break
            val subMin = decodeQ88LeToDb(payload, base)
            val subMax = decodeQ88LeToDb(payload, base + 2)
            val subRes = decodeQ88LeToDb(payload, base + 4)

            if (subMin < minDb) minDb = subMin
            if (subMax > maxDb) maxDb = subMax
            if (subRes > 0f && subRes < resDb) resDb = subRes
            parsedCount++
        }

        if (parsedCount == 0 || !minDb.isFinite() || !maxDb.isFinite()) return null
        val finalRes = if (resDb.isFinite()) resDb else 0f
        return Triple(minDb, maxDb, finalRes)
    }

    fun isValidRange(minDb: Float, maxDb: Float, resDb: Float): Boolean {
        if (!minDb.isFinite() || !maxDb.isFinite() || !resDb.isFinite()) return false
        if (resDb < 0f) return false
        if (maxDb <= minDb) return false
        if (minDb < MIN_VALID_DB) return false
        if (maxDb > MAX_VALID_DB) return false
        if ((maxDb - minDb) < MIN_VALID_SPAN_DB) return false
        return true
    }

    /**
     * Map normalized linear UI volume `[0f..1f]` to hardware dB within `[range.minDb, range.maxDb]`.
     * Uses a quadratic perceptual curve (`v * v` -> `20 * log10(v * v)`) anchored to `0 dB`
     * (or `maxDb` if `maxDb < 0`), returning `minDb` when `v <= 0.001f`, and quantized to `resDb`.
     */
    fun volumeToDb(volume: Float, range: HardwareVolumeRange): Float {
        val v = volume.coerceIn(0f, 1f)
        if (v <= MUTE_THRESHOLD) return range.minDb

        val effectiveMaxDb = if (range.maxDb > 0f && range.minDb < 0f) 0f else range.maxDb
        val rawDb = if (v >= 1.0f) {
            effectiveMaxDb
        } else {
            val attenuationDb = (20.0 * kotlin.math.log10((v * v).toDouble())).toFloat()
            effectiveMaxDb + attenuationDb
        }

        val clampedDb = rawDb.coerceIn(range.minDb, range.maxDb)
        return if (range.resDb > 0f) {
            val steps = kotlin.math.round((clampedDb - range.minDb) / range.resDb)
            (range.minDb + steps * range.resDb).coerceIn(range.minDb, range.maxDb)
        } else {
            clampedDb
        }
    }
}


/**
 * Manages the lifecycle of a USB Audio Class (1.0 & 2.0) device for bit-perfect output.
 */
class UsbAudioDevice private constructor(private val context: Context) {

    private var usbManager: UsbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private var connection: UsbDeviceConnection? = null
    private var currentDevice: UsbDevice? = null
    private var claimedControlInterface: UsbInterface? = null
    private var claimedInterface: UsbInterface? = null
    private var featureUnitId: Int = -1
    private var hardwareVolumeRange: HardwareVolumeRange? = null
    @Volatile
    private var hardwareVolumeFailed: Boolean = false
    private var hardwareVolumeFailureCount: Int = 0
    @Volatile
    var supportsHardwareVolume: Boolean = false
        private set

    fun getHardwareVolumeRange(): HardwareVolumeRange? = hardwareVolumeRange

    private var confirmedClockSourceId: Int = -1
    private val detectedClockIds = mutableListOf<Int>()

    companion object {
        private const val TAG = "UsbAudioDevice"
        private const val APP_LOG_TAG = "[AME_USB_AUDIO]"
        private const val ACTION_USB_PERMISSION_SUFFIX = ".USB_AUDIO_PERMISSION"

        @Volatile
        private var instance: UsbAudioDevice? = null

        fun getInstance(context: Context): UsbAudioDevice {
            return instance ?: synchronized(this) {
                instance ?: UsbAudioDevice(context.applicationContext).also { instance = it }
            }
        }
    }

    /**
     * Find the first connected USB audio output device.
     * Prefers a device whose AudioStreaming interface has an isochronous OUT endpoint.
     */
    fun findUsbAudioDevice(): UsbDevice? {
        var fallbackAudioDevice: UsbDevice? = null
        for (device in usbManager.deviceList.values) {
            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                if (iface.interfaceClass == UsbConstants.USB_CLASS_AUDIO &&
                    iface.interfaceSubclass == 2
                ) {
                    if (fallbackAudioDevice == null) fallbackAudioDevice = device
                    for (e in 0 until iface.endpointCount) {
                        val ep = iface.getEndpoint(e)
                        if (ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC &&
                            ep.direction == UsbConstants.USB_DIR_OUT
                        ) {
                            Log.i(
                                TAG,
                                "Found USB audio playback device: ${device.productName} " +
                                    "(vendor=0x${device.vendorId.toString(16)}, " +
                                    "product=0x${device.productId.toString(16)})"
                            )
                            return device
                        }
                    }
                }
            }
        }
        if (fallbackAudioDevice != null) {
            Log.i(
                TAG,
                "Found USB audio device (fallback): ${fallbackAudioDevice.productName}"
            )
            return fallbackAudioDevice
        }
        Log.d(TAG, "No USB audio device found")
        return null
    }

    fun hasPermission(device: UsbDevice): Boolean {
        return usbManager.hasPermission(device)
    }

    fun requestPermission(device: UsbDevice, callback: (Boolean) -> Unit) {
        if (usbManager.hasPermission(device)) {
            Log.i(TAG, "Permission already granted for ${device.productName}")
            callback(true)
            return
        }

        val intent = Intent(context.packageName + ACTION_USB_PERMISSION_SUFFIX)
        intent.setPackage(context.packageName)
        val permissionIntent = PendingIntent.getBroadcast(
            context, 0,
            intent,
            PendingIntent.FLAG_MUTABLE
        )

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action == context.packageName + ACTION_USB_PERMISSION_SUFFIX) {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    Log.i(TAG, "USB permission result: granted=$granted for ${device.productName}")
                    context.unregisterReceiver(this)
                    callback(granted)
                }
            }
        }

        val filter = IntentFilter(context.packageName + ACTION_USB_PERMISSION_SUFFIX)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }

        usbManager.requestPermission(device, permissionIntent)
        Log.i(TAG, "Permission requested for ${device.productName}")
    }

    private var cachedDeviceInfo: UsbAudioDeviceInfo? = null

    fun openDevice(device: UsbDevice): UsbAudioDeviceInfo? {
        val cached = cachedDeviceInfo
        if (cached != null && connection != null) {
            Log.i(TAG, "Device already open, reusing fd=${cached.fd}")
            return cached
        }
        closeDevice()
        val conn = usbManager.openDevice(device)
        if (conn == null) {
            Log.e(TAG, "Failed to open device ${device.productName}")
            AppLogger.e(APP_LOG_TAG, "UsbAudioDevice.openDevice failed: openDevice returned null for '${device.productName}'")
            return null
        }

        // Locate the AudioStreaming interface that actually carries an ISO OUT endpoint
        // (headsets/dongles with a microphone have a separate ISO IN AudioStreaming interface).
        var playbackInterface: UsbInterface? = null
        var firstAltEndpoint: UsbAltEndpointInfo? = null

        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.interfaceClass == UsbConstants.USB_CLASS_AUDIO &&
                iface.interfaceSubclass == 2 &&
                iface.endpointCount > 0
            ) {
                val epInfo = extractEndpoints(iface)
                if (epInfo != null) {
                    playbackInterface = iface
                    firstAltEndpoint = epInfo
                    break
                }
            }
        }

        if (playbackInterface == null || firstAltEndpoint == null) {
            Log.e(TAG, "No suitable AudioStreaming playback interface/ISO OUT endpoint found")
            AppLogger.e(APP_LOG_TAG, "UsbAudioDevice.openDevice failed: no ISO OUT AudioStreaming interface found on '${device.productName}'")
            conn.close()
            return null
        }

        val playbackInterfaceId = playbackInterface.id
        var altSettingCount = 0
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.interfaceClass == UsbConstants.USB_CLASS_AUDIO &&
                iface.interfaceSubclass == 2 &&
                iface.id == playbackInterfaceId
            ) {
                altSettingCount++
            }
        }

        // Claim the AudioControl interface (subclass 1) with force=true to detach kernel driver
        val controlInterface = (0 until device.interfaceCount)
            .map { device.getInterface(it) }
            .firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_AUDIO && it.interfaceSubclass == 1 }

        if (controlInterface != null) {
            val claimed = conn.claimInterface(controlInterface, true)
            Log.i(TAG, "Claimed AudioControl interface ${controlInterface.id} force=true: $claimed")
            if (claimed) {
                claimedControlInterface = controlInterface
            }
        }

        // Claim the playback AudioStreaming interface with force=true to detach snd-usb-audio
        val claimed = conn.claimInterface(playbackInterface, true)
        Log.i(
            TAG,
            "Claimed AudioStreaming playback interface ${playbackInterface.id} force=true: $claimed " +
                "(alt=${playbackInterface.alternateSetting}, endpoints=${playbackInterface.endpointCount})"
        )
        if (!claimed) {
            Log.e(TAG, "Failed to claim streaming interface — kernel driver may still be active")
            AppLogger.e(APP_LOG_TAG, "UsbAudioDevice.openDevice failed: claimInterface(${playbackInterface.id}) returned false")
            conn.close()
            return null
        }
        claimedInterface = playbackInterface

        // Force alt=0 specifically on the playback interface to idle any kernel stream
        val zeroAlt = (0 until device.interfaceCount)
            .map { device.getInterface(it) }
            .firstOrNull {
                it.interfaceClass == UsbConstants.USB_CLASS_AUDIO &&
                    it.interfaceSubclass == 2 &&
                    it.id == playbackInterfaceId &&
                    it.alternateSetting == 0
            }
        if (zeroAlt != null) {
            conn.setInterface(zeroAlt)
            Log.i(TAG, "Reset playback interface $playbackInterfaceId to alt=0 (zero-bandwidth)")
        }
        Thread.sleep(100)

        val isUac2 = (playbackInterface.interfaceProtocol == 0x20) ||
            (controlInterface?.interfaceProtocol == 0x20)
        val isUac3 = !isUac2 && ((playbackInterface.interfaceProtocol == 0x30) ||
            (controlInterface?.interfaceProtocol == 0x30))
        if (isUac3) {
            Log.w(TAG, "Detected UAC 3.0 device '${device.productName}'; exclusive usbdevfs mode is not supported yet")
            AppLogger.w(APP_LOG_TAG, "Detected UAC 3.0 device '${device.productName}', USB exclusive mode is not supported; falling back to system audio")
            connection = conn
            currentDevice = device
            closeDevice()
            return null
        }

        val fd = conn.fileDescriptor
        connection = conn
        currentDevice = device

        // Parse UAC descriptors scoped to this playback interface
        val altFormats = UsbAudioDescriptorParser.parseStreamingAltSettings(
            conn.rawDescriptors,
            playbackInterfaceId
        )
        parsedAltSettings = altFormats.map { Pair(it.altSetting, it.wireBitDepth) }

        val bestFormat = UsbAudioDescriptorParser.selectBestAltSetting(altFormats)
        val bestAlt = bestFormat?.altSetting ?: firstAltEndpoint.altSetting
        val bestBits = bestFormat?.wireBitDepth ?: 16

        // Resolve the exact endpoints for the selected alt setting (not blindly the first alt!)
        val resolvedEp = resolveAltEndpoint(device, playbackInterfaceId, bestAlt) ?: firstAltEndpoint

        val clockSourceId = if (isUac2) parseClockSourceId(conn) else -1
        val detectedFuId = parseFeatureUnitId(conn)
        featureUnitId = detectedFuId
        val ctrlIntfId = controlInterface?.id ?: 0
        if (detectedFuId > 0) {
            val probed = probeHardwareVolumeRange(conn, detectedFuId, ctrlIntfId, isUac2)
            if (probed != null) {
                hardwareVolumeRange = probed
                supportsHardwareVolume = true
                hardwareVolumeFailed = false
                hardwareVolumeFailureCount = 0
                Log.i(
                    TAG,
                    "Hardware volume SUPPORTED: range=[${probed.minDb}, ${probed.maxDb}] dB, " +
                        "res=${probed.resDb} dB, master=${probed.supportsMasterChannel}, stereo=${probed.supportsStereoChannels}"
                )
                AppLogger.i(
                    APP_LOG_TAG,
                    "Hardware volume supported on '${device.productName}': " +
                        "[${probed.minDb}, ${probed.maxDb}] dB step=${probed.resDb} dB " +
                        "(master=${probed.supportsMasterChannel}, stereo=${probed.supportsStereoChannels})"
                )
            } else {
                hardwareVolumeRange = null
                supportsHardwareVolume = false
                Log.i(TAG, "Hardware volume probe returned no valid range for fuId=0x${detectedFuId.toString(16)}")
            }
        } else {
            hardwareVolumeRange = null
            supportsHardwareVolume = false
        }

        val uacLabel = if (isUac2) "UAC 2.0" else "UAC 1.0"
        Log.i(
            TAG,
            "Device opened: ${device.productName} ($uacLabel), fd=$fd, " +
                "iface=$playbackInterfaceId, bestAlt=$bestAlt, wireBits=$bestBits, " +
                "epOut=0x${resolvedEp.endpointOutAddress.toString(16)}, " +
                "epFb=0x${resolvedEp.endpointFeedbackAddress.toString(16)}, " +
                "maxPacket=${resolvedEp.maxPacketSize}, interval=${resolvedEp.interval}, " +
                "altSettings=$altSettingCount, formats=$altFormats"
        )
        AppLogger.i(
            APP_LOG_TAG,
            "Opened USB DAC '${device.productName}' ($uacLabel): iface=$playbackInterfaceId, " +
                "bestAlt=$bestAlt (${bestBits}bit), epOut=0x${resolvedEp.endpointOutAddress.toString(16)}, " +
                "epFb=0x${resolvedEp.endpointFeedbackAddress.toString(16)}, " +
                "maxPkt=${resolvedEp.maxPacketSize}, interval=${resolvedEp.interval}, " +
                "formats=${altFormats.joinToString { "alt${it.altSetting}:${it.bitResolution}b/${it.subslotSizeBytes}B/${it.channelCount}ch" }}"
        )

        val info = UsbAudioDeviceInfo(
            connection = conn,
            fd = fd,
            deviceName = device.productName ?: "USB Audio Device",
            interfaceId = playbackInterfaceId,
            controlInterfaceId = controlInterface?.id ?: 0,
            endpointOutAddress = resolvedEp.endpointOutAddress,
            endpointFeedbackAddress = resolvedEp.endpointFeedbackAddress,
            maxPacketSize = resolvedEp.maxPacketSize,
            altSettingCount = altSettingCount,
            clockSourceId = clockSourceId,
            bestAltSetting = bestAlt,
            bestBitDepth = bestBits,
            isUac2 = isUac2,
            endpointOutInterval = resolvedEp.interval,
            altFormats = altFormats
        )
        cachedDeviceInfo = info
        return info
    }

    /**
     * Resolve endpoint addresses, maxPacketSize, and polling interval for a specific alt setting
     * of the currently opened playback interface.
     */
    fun getAltEndpointInfo(altSetting: Int): UsbAltEndpointInfo? {
        val device = currentDevice ?: return null
        val info = cachedDeviceInfo ?: return null
        return resolveAltEndpoint(device, info.interfaceId, altSetting)
    }

    private fun resolveAltEndpoint(
        device: UsbDevice,
        interfaceId: Int,
        altSetting: Int
    ): UsbAltEndpointInfo? {
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.interfaceClass == UsbConstants.USB_CLASS_AUDIO &&
                iface.interfaceSubclass == 2 &&
                iface.id == interfaceId &&
                iface.alternateSetting == altSetting
            ) {
                val ep = extractEndpoints(iface)
                if (ep != null) return ep
            }
        }
        return null
    }

    private fun extractEndpoints(iface: UsbInterface): UsbAltEndpointInfo? {
        var epOut = -1
        var epFb = -1
        var maxPkt = 0
        var interval = 1

        for (e in 0 until iface.endpointCount) {
            val ep = iface.getEndpoint(e)
            when {
                ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC &&
                    ep.direction == UsbConstants.USB_DIR_OUT -> {
                    epOut = ep.address
                    maxPkt = ep.maxPacketSize
                    interval = ep.interval.coerceAtLeast(1)
                }
                ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC &&
                    ep.direction == UsbConstants.USB_DIR_IN -> {
                    epFb = ep.address
                }
            }
        }
        if (epOut < 0) return null
        return UsbAltEndpointInfo(
            altSetting = iface.alternateSetting,
            endpointOutAddress = epOut,
            endpointFeedbackAddress = epFb,
            maxPacketSize = maxPkt,
            interval = interval
        )
    }

    fun resetAndReopen() {
        val conn = connection ?: return
        val fd = conn.fileDescriptor
        Log.i(TAG, "Performing REAL USBDEVFS_RESET on fd=$fd...")
        val ret = UsbAudioStream.nativeUsbReset(fd)
        Log.i(TAG, "USBDEVFS_RESET result: $ret")
        cachedDeviceInfo = null
        claimedControlInterface = null
        claimedInterface = null
    }

    private fun parseClockSourceId(conn: UsbDeviceConnection): Int {
        val raw = conn.rawDescriptors ?: return -1
        detectedClockIds.clear()

        var i = 0
        var inAudioControl = false
        var primaryClockId = -1

        while (i + 1 < raw.size) {
            val bLength = raw[i].toInt() and 0xFF
            if (bLength < 2 || i + bLength > raw.size) break

            val bDescriptorType = raw[i + 1].toInt() and 0xFF

            if (bDescriptorType == 0x04 && bLength >= 9) {
                val bInterfaceClass = raw[i + 5].toInt() and 0xFF
                val bInterfaceSubClass = raw[i + 6].toInt() and 0xFF
                val bInterfaceProtocol = raw[i + 7].toInt() and 0xFF
                inAudioControl = (bInterfaceClass == 1 && bInterfaceSubClass == 1 && bInterfaceProtocol == 0x20)
            }

            if (inAudioControl && bDescriptorType == 0x24 && bLength >= 4) {
                val bDescriptorSubtype = raw[i + 2].toInt() and 0xFF
                when (bDescriptorSubtype) {
                    0x0A -> { // CLOCK_SOURCE
                        val bClockID = raw[i + 3].toInt() and 0xFF
                        Log.i(TAG, "parseClockSourceId: found CLOCK_SOURCE bClockID=0x${bClockID.toString(16)}")
                        if (!detectedClockIds.contains(bClockID)) detectedClockIds.add(bClockID)
                        if (primaryClockId < 0) primaryClockId = bClockID
                    }
                    0x0B -> { // CLOCK_SELECTOR
                        val bClockID = raw[i + 3].toInt() and 0xFF
                        if (!detectedClockIds.contains(bClockID)) detectedClockIds.add(bClockID)
                    }
                    0x0C -> { // CLOCK_MULTIPLIER
                        val bClockID = raw[i + 3].toInt() and 0xFF
                        if (!detectedClockIds.contains(bClockID)) detectedClockIds.add(bClockID)
                    }
                    0x02 -> { // UAC2 INPUT_TERMINAL
                        if (bLength >= 8) {
                            val bCSourceID = raw[i + 7].toInt() and 0xFF
                            if (bCSourceID > 0) {
                                if (!detectedClockIds.contains(bCSourceID)) detectedClockIds.add(0, bCSourceID)
                                if (primaryClockId < 0) primaryClockId = bCSourceID
                            }
                        }
                    }
                }
            }

            i += bLength
        }

        if (primaryClockId > 0) return primaryClockId
        Log.w(TAG, "parseClockSourceId: no CLOCK_SOURCE descriptor found")
        return -1
    }

    private fun parseFeatureUnitId(conn: UsbDeviceConnection): Int {
        val raw = conn.rawDescriptors ?: return -1
        var i = 0
        var inAudioControl = false
        while (i + 1 < raw.size) {
            val bLength = raw[i].toInt() and 0xFF
            if (bLength < 2 || i + bLength > raw.size) break
            val bDescriptorType = raw[i + 1].toInt() and 0xFF
            if (bDescriptorType == 0x04 && bLength >= 9) {
                val bInterfaceClass = raw[i + 5].toInt() and 0xFF
                val bInterfaceSubClass = raw[i + 6].toInt() and 0xFF
                inAudioControl = (bInterfaceClass == 1 && bInterfaceSubClass == 1)
            }
            if (inAudioControl && bDescriptorType == 0x24 && bLength >= 4) {
                val bDescriptorSubtype = raw[i + 2].toInt() and 0xFF
                if (bDescriptorSubtype == 0x06) { // FEATURE_UNIT
                    val bUnitID = raw[i + 3].toInt() and 0xFF
                    Log.i(TAG, "parseFeatureUnitId: found FEATURE_UNIT bUnitID=0x${bUnitID.toString(16)}")
                    return bUnitID
                }
            }
            i += bLength
        }
        return -1
    }

    /** Parsed alt settings: (altNumber, wireBitDepth) */
    private var parsedAltSettings: List<Pair<Int, Int>> = emptyList()

    fun findAltSettingForBitDepth(targetBitDepth: Int): Pair<Int, Int> {
        if (parsedAltSettings.isEmpty()) {
            val info = cachedDeviceInfo ?: return Pair(1, 16)
            return Pair(info.bestAltSetting, info.bestBitDepth)
        }
        val exact = parsedAltSettings.firstOrNull { it.second == targetBitDepth }
        if (exact != null) return exact
        val higher = parsedAltSettings
            .filter { it.second > targetBitDepth }
            .minByOrNull { it.second }
        if (higher != null) return higher
        return parsedAltSettings.maxByOrNull { it.second } ?: Pair(1, 16)
    }

    fun closeDevice() {
        cachedDeviceInfo = null
        featureUnitId = -1
        hardwareVolumeRange = null
        hardwareVolumeFailed = false
        hardwareVolumeFailureCount = 0
        supportsHardwareVolume = false
        confirmedClockSourceId = -1
        detectedClockIds.clear()
        parsedAltSettings = emptyList()
        claimedControlInterface?.let { iface ->
            try { connection?.releaseInterface(iface) } catch (_: Exception) {}
            claimedControlInterface = null
        }
        claimedInterface?.let { iface ->
            try { connection?.releaseInterface(iface) } catch (_: Exception) {}
            claimedInterface = null
        }
        try { connection?.close() } catch (_: Exception) {}
        connection = null
        currentDevice = null
        Log.i(TAG, "USB device closed and all interfaces released")
    }

    fun closeDeviceAndReset() {
        val conn = connection
        if (conn != null) {
            val fd = conn.fileDescriptor
            try {
                setAltSetting(0)
                Log.i(TAG, "Releasing USB interfaces and re-binding kernel ALSA driver via nativeUsbReleaseAndRebind...")
                UsbAudioStream.nativeUsbReleaseAndRebind(fd)
            } catch (e: Exception) {
                Log.w(TAG, "nativeUsbReleaseAndRebind failed: ${e.message}")
            }
        }
        closeDevice()
    }

    private fun probeChannelVolumeRange(
        conn: UsbDeviceConnection,
        fuId: Int,
        ctrlIntfId: Int,
        channel: Int,
        isUac2: Boolean
    ): Triple<Float, Float, Float>? {
        val wValue = (0x02 shl 8) or channel
        val wIndex = (fuId shl 8) or ctrlIntfId
        return try {
            if (isUac2) {
                val buf = ByteArray(64)
                val ret = conn.controlTransfer(
                    0xA1, // Device-to-Host, Class, Interface
                    0x02, // UAC 2.0 RANGE
                    wValue,
                    wIndex,
                    buf,
                    buf.size,
                    200
                )
                if (ret >= 8) {
                    val parsed = UsbHardwareVolumeHelper.parseUac2Range(buf, ret)
                    if (parsed != null && UsbHardwareVolumeHelper.isValidRange(parsed.first, parsed.second, parsed.third)) {
                        parsed
                    } else null
                } else null
            } else {
                val minBuf = ByteArray(2)
                val maxBuf = ByteArray(2)
                val resBuf = ByteArray(2)
                val minRet = conn.controlTransfer(0xA1, 0x82, wValue, wIndex, minBuf, 2, 200)
                if (minRet < 2) return null
                val maxRet = conn.controlTransfer(0xA1, 0x83, wValue, wIndex, maxBuf, 2, 200)
                if (maxRet < 2) return null
                val resRet = conn.controlTransfer(0xA1, 0x84, wValue, wIndex, resBuf, 2, 200)
                val minDb = UsbHardwareVolumeHelper.decodeQ88LeToDb(minBuf)
                val maxDb = UsbHardwareVolumeHelper.decodeQ88LeToDb(maxBuf)
                val resDb = if (resRet >= 2) UsbHardwareVolumeHelper.decodeQ88LeToDb(resBuf).coerceAtLeast(0f) else 0f
                if (UsbHardwareVolumeHelper.isValidRange(minDb, maxDb, resDb)) {
                    Triple(minDb, maxDb, resDb)
                } else null
            }
        } catch (e: Exception) {
            Log.d(TAG, "probeChannelVolumeRange(ch=$channel, isUac2=$isUac2) failed: ${e.message}")
            null
        }
    }

    private fun probeHardwareVolumeRange(
        conn: UsbDeviceConnection,
        fuId: Int,
        ctrlIntfId: Int,
        isUac2: Boolean
    ): HardwareVolumeRange? {
        val master = probeChannelVolumeRange(conn, fuId, ctrlIntfId, 0, isUac2)
        if (master != null) {
            return HardwareVolumeRange(
                minDb = master.first,
                maxDb = master.second,
                resDb = master.third,
                supportsMasterChannel = true,
                supportsStereoChannels = false
            )
        }

        val left = probeChannelVolumeRange(conn, fuId, ctrlIntfId, 1, isUac2)
        val right = probeChannelVolumeRange(conn, fuId, ctrlIntfId, 2, isUac2)
        if (left != null && right != null) {
            val commonMin = maxOf(left.first, right.first)
            val commonMax = minOf(left.second, right.second)
            val commonRes = maxOf(left.third, right.third)
            if (UsbHardwareVolumeHelper.isValidRange(commonMin, commonMax, commonRes)) {
                return HardwareVolumeRange(
                    minDb = commonMin,
                    maxDb = commonMax,
                    resDb = commonRes,
                    supportsMasterChannel = false,
                    supportsStereoChannels = true
                )
            }
        }

        return null
    }

    fun setHardwareVolume(volume: Float): Boolean {
        if (!supportsHardwareVolume || hardwareVolumeFailed) return false
        val range = hardwareVolumeRange ?: return false
        val conn = connection ?: return false
        val fuId = featureUnitId.takeIf { it > 0 } ?: return false

        val db = UsbHardwareVolumeHelper.volumeToDb(volume, range)
        val data = UsbHardwareVolumeHelper.encodeDbToQ88Le(db)
        val ctrlIntfId = cachedDeviceInfo?.controlInterfaceId ?: 0
        val wIndex = (fuId shl 8) or ctrlIntfId

        val success = try {
            if (range.supportsMasterChannel) {
                val ret = conn.controlTransfer(
                    0x21,
                    0x01,
                    (0x02 shl 8) or 0x00,
                    wIndex,
                    data,
                    2,
                    200
                )
                ret >= 0
            } else if (range.supportsStereoChannels) {
                val retL = conn.controlTransfer(
                    0x21,
                    0x01,
                    (0x02 shl 8) or 0x01,
                    wIndex,
                    data,
                    2,
                    200
                )
                val retR = conn.controlTransfer(
                    0x21,
                    0x01,
                    (0x02 shl 8) or 0x02,
                    wIndex,
                    data,
                    2,
                    200
                )
                retL >= 0 && retR >= 0
            } else {
                false
            }
        } catch (e: Exception) {
            Log.d(TAG, "Hardware volume control transfer failed: ${e.message}")
            false
        }

        if (success) {
            hardwareVolumeFailureCount = 0
            return true
        } else {
            hardwareVolumeFailureCount++
            if (hardwareVolumeFailureCount >= 2) {
                hardwareVolumeFailed = true
                Log.w(TAG, "Hardware volume disabled after $hardwareVolumeFailureCount consecutive failures; falling back to software volume")
            }
            return false
        }
    }

    /**
     * Set sample rate on the DAC.
     * - UAC 1.0: sends 3-byte LE SET_CUR directly to the ISO OUT endpoint (0x22 / 0x01 / 0x0100).
     *   Does NOT spam UAC 2.0 Clock Source requests on AudioControl interface 0.
     * - UAC 2.0: sends 4-byte LE SET_CUR to the Clock Source entity and verifies with GET_CUR.
     */
    fun setSampleRate(sampleRateHz: Int, endpointOutOverride: Int = -1): Boolean {
        val conn = connection ?: return false
        val isUac2 = cachedDeviceInfo?.isUac2 ?: true
        val epOut = if (endpointOutOverride > 0) endpointOutOverride else (cachedDeviceInfo?.endpointOutAddress ?: -1)

        if (!isUac2) {
            if (epOut > 0) {
                val epData = ByteArray(3)
                epData[0] = (sampleRateHz and 0xFF).toByte()
                epData[1] = ((sampleRateHz shr 8) and 0xFF).toByte()
                epData[2] = ((sampleRateHz shr 16) and 0xFF).toByte()
                val retEp = conn.controlTransfer(
                    0x22,   // Host-to-Device, Class, Endpoint
                    0x01,   // SET_CUR
                    0x0100, // SAMPLING_FREQ_CONTROL
                    epOut,  // endpoint address
                    epData,
                    3,
                    1000
                )
                if (retEp >= 0) {
                    Log.i(TAG, "setSampleRate($sampleRateHz Hz): UAC1 SUCCESS on ep 0x${epOut.toString(16)}")
                    return true
                }
                Log.w(TAG, "setSampleRate($sampleRateHz Hz): UAC1 endpoint SET_CUR returned $retEp on ep 0x${epOut.toString(16)} (device may use fixed/auto rate)")
            }
            return false
        }

        val data = ByteArray(4)
        data[0] = (sampleRateHz and 0xFF).toByte()
        data[1] = ((sampleRateHz shr 8) and 0xFF).toByte()
        data[2] = ((sampleRateHz shr 16) and 0xFF).toByte()
        data[3] = ((sampleRateHz shr 24) and 0xFF).toByte()

        val detectedId = cachedDeviceInfo?.clockSourceId ?: -1
        val ctrlIntfId = cachedDeviceInfo?.controlInterfaceId ?: 0

        val candidateIds = mutableListOf<Int>()
        if (confirmedClockSourceId > 0) candidateIds.add(confirmedClockSourceId)
        if (detectedId > 0 && !candidateIds.contains(detectedId)) candidateIds.add(detectedId)
        for (id in detectedClockIds) {
            if (!candidateIds.contains(id)) candidateIds.add(id)
        }
        val commonIds = listOf(
            0x29, 0x28, 0x2A, 0x05, 0x0A, 0x09, 0x0B, 0x0C, 0x0D,
            0x04, 0x06, 0x07, 0x08, 0x10, 0x11, 0x12, 0x20, 0x21, 0x22, 0x30, 0x40, 0x01, 0x02, 0x03
        )
        for (id in commonIds) {
            if (!candidateIds.contains(id)) candidateIds.add(id)
        }

        var fallbackAcceptedCsId = -1
        var fallbackWIndex = -1

        for (csId in candidateIds) {
            val indices = if (ctrlIntfId != 0) intArrayOf((csId shl 8) or ctrlIntfId, (csId shl 8) or 0)
            else intArrayOf((csId shl 8) or 0)
            for (wIndex in indices) {
                val ret = conn.controlTransfer(
                    0x21,
                    0x01,
                    0x0100,
                    wIndex,
                    data,
                    data.size,
                    500
                )
                if (ret >= 0) {
                    val readBuf = ByteArray(4)
                    val readRet = conn.controlTransfer(
                        0xA1,
                        0x01,
                        0x0100,
                        wIndex,
                        readBuf,
                        readBuf.size,
                        500
                    )
                    if (readRet >= 4) {
                        val verified = (readBuf[0].toInt() and 0xFF) or
                            ((readBuf[1].toInt() and 0xFF) shl 8) or
                            ((readBuf[2].toInt() and 0xFF) shl 16) or
                            ((readBuf[3].toInt() and 0xFF) shl 24)
                        if (verified == sampleRateHz) {
                            confirmedClockSourceId = csId
                            Log.i(TAG, "setSampleRate($sampleRateHz Hz): VERIFIED SUCCESS with clockSourceId=0x${csId.toString(16)} (wIndex=0x${wIndex.toString(16)})")
                            return true
                        }
                    }
                    if (fallbackAcceptedCsId < 0) {
                        fallbackAcceptedCsId = csId
                        fallbackWIndex = wIndex
                    }
                }
            }
        }

        if (fallbackAcceptedCsId > 0) {
            confirmedClockSourceId = fallbackAcceptedCsId
            Log.i(TAG, "setSampleRate($sampleRateHz Hz): SET_CUR accepted on clockSourceId=0x${fallbackAcceptedCsId.toString(16)} (wIndex=0x${fallbackWIndex.toString(16)})")
            return true
        }

        if (epOut > 0) {
            val epData = ByteArray(3)
            epData[0] = (sampleRateHz and 0xFF).toByte()
            epData[1] = ((sampleRateHz shr 8) and 0xFF).toByte()
            epData[2] = ((sampleRateHz shr 16) and 0xFF).toByte()
            val retEp = conn.controlTransfer(0x22, 0x01, 0x0100, epOut, epData, 3, 1000)
            if (retEp >= 0) {
                Log.i(TAG, "setSampleRate($sampleRateHz Hz): SUCCESS via endpoint fallback 0x${epOut.toString(16)}")
                return true
            }
        }

        Log.w(TAG, "setSampleRate($sampleRateHz Hz): all clock source IDs failed, DAC may auto-detect")
        return false
    }

    fun readSampleRate(endpointOutOverride: Int = -1): Int {
        val conn = connection ?: return -1
        val isUac2 = cachedDeviceInfo?.isUac2 ?: true

        if (!isUac2) {
            val epOut = if (endpointOutOverride > 0) endpointOutOverride else (cachedDeviceInfo?.endpointOutAddress ?: -1)
            if (epOut > 0) {
                val epData = ByteArray(3)
                val ret = conn.controlTransfer(
                    0xA2,   // Device-to-Host, Class, Endpoint
                    0x81,   // UAC 1.0 GET_CUR
                    0x0100, // SAMPLING_FREQ_CONTROL
                    epOut,
                    epData,
                    3,
                    500
                )
                if (ret >= 3) {
                    val rate = (epData[0].toInt() and 0xFF) or
                        ((epData[1].toInt() and 0xFF) shl 8) or
                        ((epData[2].toInt() and 0xFF) shl 16)
                    Log.i(TAG, "readSampleRate: UAC1 GET_CUR ep 0x${epOut.toString(16)} returned $rate Hz")
                    return rate
                }
            }
            return -1
        }

        val data = ByteArray(4)
        val detectedId = cachedDeviceInfo?.clockSourceId ?: -1
        val ctrlIntfId = cachedDeviceInfo?.controlInterfaceId ?: 0
        val candidateIds = mutableListOf<Int>()
        if (confirmedClockSourceId > 0) candidateIds.add(confirmedClockSourceId)
        if (detectedId > 0 && !candidateIds.contains(detectedId)) candidateIds.add(detectedId)
        for (id in detectedClockIds) {
            if (!candidateIds.contains(id)) candidateIds.add(id)
        }
        val commonIds = listOf(
            0x29, 0x28, 0x2A, 0x05, 0x0A, 0x09, 0x0B, 0x0C, 0x0D,
            0x04, 0x06, 0x07, 0x08, 0x10, 0x11, 0x12, 0x20, 0x21, 0x22, 0x30, 0x40, 0x01, 0x02, 0x03
        )
        for (id in commonIds) {
            if (!candidateIds.contains(id)) candidateIds.add(id)
        }
        for (csId in candidateIds) {
            val indices = if (ctrlIntfId != 0) intArrayOf((csId shl 8) or ctrlIntfId, (csId shl 8) or 0)
            else intArrayOf((csId shl 8) or 0)
            for (wIndex in indices) {
                val ret = conn.controlTransfer(0xA1, 0x01, 0x0100, wIndex, data, data.size, 500)
                if (ret >= 4) {
                    val rate = (data[0].toInt() and 0xFF) or
                        ((data[1].toInt() and 0xFF) shl 8) or
                        ((data[2].toInt() and 0xFF) shl 16) or
                        ((data[3].toInt() and 0xFF) shl 24)
                    Log.i(TAG, "readSampleRate: GET_CUR clockSourceId=0x${csId.toString(16)} returned $rate Hz")
                    return rate
                }
            }
        }
        Log.w(TAG, "readSampleRate: all GET_CUR attempts failed")
        return -1
    }

    fun readClockValid(): Boolean {
        val conn = connection ?: return false
        if (cachedDeviceInfo?.isUac2 == false) return true

        val data = ByteArray(1)
        val detectedId = cachedDeviceInfo?.clockSourceId ?: -1
        val ctrlIntfId = cachedDeviceInfo?.controlInterfaceId ?: 0
        val candidateIds = mutableListOf<Int>()
        if (confirmedClockSourceId > 0) candidateIds.add(confirmedClockSourceId)
        if (detectedId > 0 && !candidateIds.contains(detectedId)) candidateIds.add(detectedId)
        for (id in detectedClockIds) {
            if (!candidateIds.contains(id)) candidateIds.add(id)
        }
        val commonIds = listOf(0x29, 0x28, 0x2A, 0x05, 0x0A, 0x09, 0x0B, 0x0C, 0x01, 0x02, 0x03)
        for (id in commonIds) {
            if (!candidateIds.contains(id)) candidateIds.add(id)
        }
        for (csId in candidateIds) {
            val indices = if (ctrlIntfId != 0) intArrayOf((csId shl 8) or ctrlIntfId, (csId shl 8) or 0)
            else intArrayOf((csId shl 8) or 0)
            for (wIndex in indices) {
                val ret = conn.controlTransfer(0xA1, 0x01, 0x0200, wIndex, data, 1, 500)
                if (ret >= 1) {
                    val valid = (data[0].toInt() and 0x01) == 1
                    Log.i(TAG, "readClockValid: clockSourceId=0x${csId.toString(16)} valid=$valid")
                    return valid
                }
            }
        }
        return true
    }

    /**
     * Set the alternate setting specifically on the playback streaming interface.
     */
    fun setAltSetting(altSetting: Int): Boolean {
        val conn = connection ?: return false
        val device = currentDevice ?: return false
        val targetIfaceId = cachedDeviceInfo?.interfaceId ?: claimedInterface?.id

        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.interfaceClass == UsbConstants.USB_CLASS_AUDIO &&
                iface.interfaceSubclass == 2 &&
                (targetIfaceId == null || iface.id == targetIfaceId) &&
                iface.alternateSetting == altSetting
            ) {
                val result = conn.setInterface(iface)
                Log.i(
                    TAG,
                    "setAltSetting($altSetting) via Java API: $result " +
                        "(iface id=${iface.id}, endpoints=${iface.endpointCount})"
                )
                return result
            }
        }

        Log.w(TAG, "setAltSetting($altSetting): no matching playback UsbInterface (id=$targetIfaceId) found")
        return false
    }
}
