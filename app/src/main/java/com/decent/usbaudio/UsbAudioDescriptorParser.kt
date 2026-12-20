package com.decent.usbaudio

/**
 * Pure descriptor parser and packet-rate calculator for USB Audio Class 1.0 and 2.0.
 * Kept free of Android framework dependencies so it can be unit-tested on the JVM.
 */
data class UsbAltSettingFormat(
    val interfaceId: Int,
    val altSetting: Int,
    val isUac2: Boolean,
    val subslotSizeBytes: Int,
    val bitResolution: Int,
    val wireBitDepth: Int,
    val channelCount: Int,
    val supportedSampleRates: List<Int> = emptyList(),
    val minSampleRate: Int? = null,
    val maxSampleRate: Int? = null
) {
    fun supportsSampleRate(sampleRateHz: Int): Boolean {
        if (sampleRateHz <= 0) return true
        if (minSampleRate != null && maxSampleRate != null) {
            return sampleRateHz in minSampleRate..maxSampleRate
        }
        if (supportedSampleRates.isNotEmpty()) {
            return supportedSampleRates.contains(sampleRateHz)
        }
        // UAC 2.0 sample rates are queried via Clock Source RANGE, not Format Type I.
        return true
    }
}

object UsbAudioDescriptorParser {

    /**
     * Parse AudioStreaming Format Type I (PCM) descriptors from raw USB descriptors.
     *
     * Handles both:
     * - UAC 1.0 (`bInterfaceProtocol == 0x00`):
     *   offset 3 = bFormatType (0x01), offset 4 = bNrChannels, offset 5 = bSubframeSize,
     *   offset 6 = bBitResolution, offset 7 = bSamFreqType, offset 8.. = 3-byte LE rates.
     * - UAC 2.0 (`bInterfaceProtocol == 0x20`):
     *   offset 3 = bFormatType (0x01), offset 4 = bSubslotSize, offset 5 = bBitResolution.
     *
     * @param raw Raw USB configuration descriptors from `UsbDeviceConnection.rawDescriptors`.
     * @param targetInterfaceId Streaming interface number to filter by, or `-1` for all.
     */
    fun parseStreamingAltSettings(
        raw: ByteArray?,
        targetInterfaceId: Int = -1
    ): List<UsbAltSettingFormat> {
        if (raw == null || raw.isEmpty()) return emptyList()

        val result = mutableListOf<UsbAltSettingFormat>()
        var i = 0
        var inTargetStreaming = false
        var currentInterfaceId = -1
        var currentAlt = 0
        var currentIsUac2 = false
        var currentUac2Channels = 2

        while (i + 1 < raw.size) {
            val bLength = raw[i].toInt() and 0xFF
            if (bLength < 2 || i + bLength > raw.size) break

            val bDescriptorType = raw[i + 1].toInt() and 0xFF

            // Interface descriptor (0x04)
            if (bDescriptorType == 0x04 && bLength >= 9) {
                val ifaceId = raw[i + 2].toInt() and 0xFF
                val altSetting = raw[i + 3].toInt() and 0xFF
                val ifaceClass = raw[i + 5].toInt() and 0xFF
                val ifaceSubClass = raw[i + 6].toInt() and 0xFF
                val ifaceProtocol = raw[i + 7].toInt() and 0xFF

                inTargetStreaming = (ifaceClass == 1 && ifaceSubClass == 2 &&
                        (targetInterfaceId < 0 || ifaceId == targetInterfaceId))
                if (inTargetStreaming) {
                    currentInterfaceId = ifaceId
                    currentAlt = altSetting
                    currentIsUac2 = (ifaceProtocol == 0x20)
                    currentUac2Channels = 2
                }
            }

            // CS_INTERFACE (0x24) inside target AudioStreaming interface
            if (inTargetStreaming && currentAlt > 0 && bDescriptorType == 0x24 && bLength >= 4) {
                val subtype = raw[i + 2].toInt() and 0xFF

                // UAC 2.0 AS_GENERAL (subtype 0x01) carries bNrChannels at offset 10
                if (currentIsUac2 && subtype == 0x01 && bLength >= 11) {
                    val ch = raw[i + 10].toInt() and 0xFF
                    if (ch in 1..8) currentUac2Channels = ch
                }

                // FORMAT_TYPE (subtype 0x02)
                if (subtype == 0x02 && bLength >= 6) {
                    val formatType = raw[i + 3].toInt() and 0xFF
                    if (formatType == 0x01) { // FORMAT_TYPE_I (PCM)
                        if (currentIsUac2) {
                            val subslotSize = raw[i + 4].toInt() and 0xFF
                            val bitResolution = raw[i + 5].toInt() and 0xFF
                            val wireBits = resolveWireBitDepth(subslotSize, bitResolution)
                            result.add(
                                UsbAltSettingFormat(
                                    interfaceId = currentInterfaceId,
                                    altSetting = currentAlt,
                                    isUac2 = true,
                                    subslotSizeBytes = subslotSize,
                                    bitResolution = bitResolution,
                                    wireBitDepth = wireBits,
                                    channelCount = currentUac2Channels
                                )
                            )
                        } else if (bLength >= 7) {
                            val channels = (raw[i + 4].toInt() and 0xFF).coerceAtLeast(1)
                            val subframeSize = raw[i + 5].toInt() and 0xFF
                            val bitResolution = raw[i + 6].toInt() and 0xFF
                            val wireBits = resolveWireBitDepth(subframeSize, bitResolution)

                            var minRate: Int? = null
                            var maxRate: Int? = null
                            val rates = mutableListOf<Int>()

                            if (bLength >= 8) {
                                val samFreqType = raw[i + 7].toInt() and 0xFF
                                if (samFreqType == 0 && bLength >= 14) {
                                    minRate = readU24Le(raw, i + 8)
                                    maxRate = readU24Le(raw, i + 11)
                                } else if (samFreqType > 0) {
                                    for (k in 0 until samFreqType) {
                                        val off = i + 8 + k * 3
                                        if (off + 2 < i + bLength) {
                                            rates.add(readU24Le(raw, off))
                                        }
                                    }
                                }
                            }

                            result.add(
                                UsbAltSettingFormat(
                                    interfaceId = currentInterfaceId,
                                    altSetting = currentAlt,
                                    isUac2 = false,
                                    subslotSizeBytes = subframeSize,
                                    bitResolution = bitResolution,
                                    wireBitDepth = wireBits,
                                    channelCount = channels,
                                    supportedSampleRates = rates,
                                    minSampleRate = minRate,
                                    maxSampleRate = maxRate
                                )
                            )
                        }
                    }
                }
            }

            i += bLength
        }

        return result
    }

    /**
     * Select the best alt setting for the requested sample rate and channel count.
     * Prefers matching channel count and supported sample rate, then highest bit resolution.
     */
    fun selectBestAltSetting(
        formats: List<UsbAltSettingFormat>,
        preferredSampleRate: Int = 0,
        preferredChannels: Int = 2
    ): UsbAltSettingFormat? {
        if (formats.isEmpty()) return null

        val channelMatched = formats.filter { it.channelCount == preferredChannels }
            .ifEmpty { formats.filter { it.channelCount >= 2 } }
            .ifEmpty { formats }

        val rateMatched = if (preferredSampleRate > 0) {
            channelMatched.filter { it.supportsSampleRate(preferredSampleRate) }
                .ifEmpty { channelMatched }
        } else {
            channelMatched
        }

        return rateMatched.maxWithOrNull(
            compareBy<UsbAltSettingFormat> { it.bitResolution }
                .thenBy { it.wireBitDepth }
                .thenBy { -it.altSetting }
        )
    }

    /**
     * Compute the effective USB isochronous packet rate (packets per second).
     *
     * - UAC 2.0 (High-Speed): 8000 microframes/s divided by 2^(bInterval - 1)
     * - UAC 1.0 (Full-Speed): 1000 frames/s divided by 2^(bInterval - 1)
     *
     * Includes a maxPacketSize sanity check for rare UAC 1.0 High-Speed devices.
     */
    fun computePacketsPerSecond(
        isUac2: Boolean,
        bInterval: Int,
        sampleRate: Int,
        bytesPerFrame: Int,
        maxPacketSize: Int
    ): Double {
        val shift = (bInterval - 1).coerceIn(0, 4)
        val intervalUnits = 1 shl shift
        val baseRate = if (isUac2) 8000.0 else 1000.0
        var pps = baseRate / intervalUnits

        if (!isUac2 && maxPacketSize > 0 && sampleRate > 0 && bytesPerFrame > 0) {
            val nominalBytes = (sampleRate / pps) * bytesPerFrame
            val hsBytes = (sampleRate / (pps * 8.0)) * bytesPerFrame
            if (nominalBytes > maxPacketSize * 1.1 && hsBytes <= maxPacketSize) {
                pps *= 8.0
            }
        }
        return pps
    }

    internal fun resolveWireBitDepth(subslotSizeBytes: Int, bitResolution: Int): Int {
        return when (subslotSizeBytes) {
            2 -> 16
            3 -> 24
            4 -> 32
            else -> when {
                bitResolution >= 32 -> 32
                bitResolution >= 24 -> 24
                else -> 16
            }
        }
    }

    private fun readU24Le(raw: ByteArray, offset: Int): Int {
        return (raw[offset].toInt() and 0xFF) or
                ((raw[offset + 1].toInt() and 0xFF) shl 8) or
                ((raw[offset + 2].toInt() and 0xFF) shl 16)
    }
}
