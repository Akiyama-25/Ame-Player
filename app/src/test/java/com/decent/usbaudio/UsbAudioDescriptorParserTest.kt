package com.decent.usbaudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbAudioDescriptorParserTest {

    private fun intfDescriptor(
        ifaceId: Int,
        altSetting: Int,
        numEndpoints: Int,
        ifaceClass: Int,
        ifaceSubClass: Int,
        ifaceProtocol: Int
    ): ByteArray = byteArrayOf(
        9, 0x04,
        ifaceId.toByte(),
        altSetting.toByte(),
        numEndpoints.toByte(),
        ifaceClass.toByte(),
        ifaceSubClass.toByte(),
        ifaceProtocol.toByte(),
        0
    )

    private fun uac1FormatTypeI(
        channels: Int,
        subframeSize: Int,
        bitResolution: Int,
        discreteRates: List<Int>
    ): ByteArray {
        val len = 8 + discreteRates.size * 3
        val out = ByteArray(len)
        out[0] = len.toByte()
        out[1] = 0x24 // CS_INTERFACE
        out[2] = 0x02 // FORMAT_TYPE
        out[3] = 0x01 // FORMAT_TYPE_I
        out[4] = channels.toByte()
        out[5] = subframeSize.toByte()
        out[6] = bitResolution.toByte()
        out[7] = discreteRates.size.toByte()
        discreteRates.forEachIndexed { idx, rate ->
            val off = 8 + idx * 3
            out[off] = (rate and 0xFF).toByte()
            out[off + 1] = ((rate shr 8) and 0xFF).toByte()
            out[off + 2] = ((rate shr 16) and 0xFF).toByte()
        }
        return out
    }

    private fun uac1FormatTypeIContinuous(
        channels: Int,
        subframeSize: Int,
        bitResolution: Int,
        minRate: Int,
        maxRate: Int
    ): ByteArray {
        val out = ByteArray(14)
        out[0] = 14
        out[1] = 0x24
        out[2] = 0x02
        out[3] = 0x01
        out[4] = channels.toByte()
        out[5] = subframeSize.toByte()
        out[6] = bitResolution.toByte()
        out[7] = 0 // continuous
        out[8] = (minRate and 0xFF).toByte()
        out[9] = ((minRate shr 8) and 0xFF).toByte()
        out[10] = ((minRate shr 16) and 0xFF).toByte()
        out[11] = (maxRate and 0xFF).toByte()
        out[12] = ((maxRate shr 8) and 0xFF).toByte()
        out[13] = ((maxRate shr 16) and 0xFF).toByte()
        return out
    }

    private fun uac2AsGeneral(channels: Int): ByteArray {
        val out = ByteArray(16)
        out[0] = 16
        out[1] = 0x24 // CS_INTERFACE
        out[2] = 0x01 // AS_GENERAL
        out[10] = channels.toByte()
        return out
    }

    private fun uac2FormatTypeI(subslotSize: Int, bitResolution: Int): ByteArray = byteArrayOf(
        6, 0x24, 0x02, 0x01, subslotSize.toByte(), bitResolution.toByte()
    )

    private fun concat(vararg chunks: ByteArray): ByteArray {
        val total = chunks.sumOf { it.size }
        val result = ByteArray(total)
        var pos = 0
        for (c in chunks) {
            System.arraycopy(c, 0, result, pos, c.size)
            pos += c.size
        }
        return result
    }

    @Test
    fun parsesUac1HeadsetPlaybackInterfaceAndIgnoresCaptureInterface() {
        val raw = concat(
            // AudioControl iface 0 (UAC 1.0)
            intfDescriptor(0, 0, 0, 1, 1, 0x00),
            // Capture AudioStreaming iface 1 (mono 16-bit)
            intfDescriptor(1, 0, 0, 1, 2, 0x00),
            intfDescriptor(1, 1, 1, 1, 2, 0x00),
            uac1FormatTypeI(channels = 1, subframeSize = 2, bitResolution = 16, discreteRates = listOf(48000)),
            // Playback AudioStreaming iface 2 (alt 1: 16-bit 44.1/48k, alt 2: 24-bit 3-byte 44.1/48/96k)
            intfDescriptor(2, 0, 0, 1, 2, 0x00),
            intfDescriptor(2, 1, 1, 1, 2, 0x00),
            uac1FormatTypeI(channels = 2, subframeSize = 2, bitResolution = 16, discreteRates = listOf(44100, 48000)),
            intfDescriptor(2, 2, 1, 1, 2, 0x00),
            uac1FormatTypeI(channels = 2, subframeSize = 3, bitResolution = 24, discreteRates = listOf(44100, 48000, 96000))
        )

        val formats = UsbAudioDescriptorParser.parseStreamingAltSettings(raw, targetInterfaceId = 2)
        assertEquals(2, formats.size)

        val alt1 = formats[0]
        assertFalse(alt1.isUac2)
        assertEquals(1, alt1.altSetting)
        assertEquals(2, alt1.subslotSizeBytes)
        assertEquals(16, alt1.bitResolution)
        assertEquals(16, alt1.wireBitDepth)
        assertEquals(2, alt1.channelCount)
        assertEquals(listOf(44100, 48000), alt1.supportedSampleRates)

        val alt2 = formats[1]
        assertFalse(alt2.isUac2)
        assertEquals(2, alt2.altSetting)
        assertEquals(3, alt2.subslotSizeBytes)
        assertEquals(24, alt2.bitResolution)
        assertEquals(24, alt2.wireBitDepth)
        assertEquals(listOf(44100, 48000, 96000), alt2.supportedSampleRates)

        val bestFor96k = UsbAudioDescriptorParser.selectBestAltSetting(formats, preferredSampleRate = 96000, preferredChannels = 2)
        assertNotNull(bestFor96k)
        assertEquals(2, bestFor96k!!.altSetting)
        assertEquals(24, bestFor96k.wireBitDepth)
    }

    @Test
    fun parsesUac1ContinuousRatesAnd24BitIn4ByteSubframe() {
        val raw = concat(
            intfDescriptor(1, 0, 0, 1, 2, 0x00),
            intfDescriptor(1, 1, 1, 1, 2, 0x00),
            uac1FormatTypeIContinuous(channels = 2, subframeSize = 4, bitResolution = 24, minRate = 44100, maxRate = 96000)
        )

        val formats = UsbAudioDescriptorParser.parseStreamingAltSettings(raw, targetInterfaceId = 1)
        assertEquals(1, formats.size)
        val f = formats[0]
        assertEquals(4, f.subslotSizeBytes)
        assertEquals(24, f.bitResolution)
        assertEquals(32, f.wireBitDepth)
        assertTrue(f.supportsSampleRate(48000))
        assertFalse(f.supportsSampleRate(192000))
    }

    @Test
    fun parsesUac2FormatTypeIWithSubslotSize() {
        val raw = concat(
            intfDescriptor(1, 0, 0, 1, 2, 0x20),
            intfDescriptor(1, 1, 2, 1, 2, 0x20),
            uac2AsGeneral(channels = 2),
            uac2FormatTypeI(subslotSize = 4, bitResolution = 24),
            intfDescriptor(1, 2, 2, 1, 2, 0x20),
            uac2AsGeneral(channels = 2),
            uac2FormatTypeI(subslotSize = 4, bitResolution = 32)
        )

        val formats = UsbAudioDescriptorParser.parseStreamingAltSettings(raw, targetInterfaceId = 1)
        assertEquals(2, formats.size)
        assertTrue(formats[0].isUac2)
        assertEquals(32, formats[0].wireBitDepth)
        assertEquals(24, formats[0].bitResolution)
        assertEquals(32, formats[1].bitResolution)

        val best = UsbAudioDescriptorParser.selectBestAltSetting(formats, preferredSampleRate = 384000)
        assertEquals(2, best!!.altSetting)
        assertEquals(32, best.wireBitDepth)
    }

    @Test
    fun computesPacketsPerSecondForUac1FullSpeedAndUac2HighSpeed() {
        // UAC 1.0 Full-Speed: 48kHz 24-bit stereo (6 bytes/frame), bInterval=1, maxPkt=294 -> 1000 pps
        assertEquals(
            1000.0,
            UsbAudioDescriptorParser.computePacketsPerSecond(
                isUac2 = false, bInterval = 1, sampleRate = 48000, bytesPerFrame = 6, maxPacketSize = 294
            ),
            0.001
        )

        // UAC 2.0 High-Speed: 48kHz 32-bit stereo, bInterval=1 -> 8000 pps
        assertEquals(
            8000.0,
            UsbAudioDescriptorParser.computePacketsPerSecond(
                isUac2 = true, bInterval = 1, sampleRate = 48000, bytesPerFrame = 8, maxPacketSize = 392
            ),
            0.001
        )

        // UAC 2.0 High-Speed with bInterval=4 (2^(4-1) = 8 microframes = 1ms) -> 1000 pps
        assertEquals(
            1000.0,
            UsbAudioDescriptorParser.computePacketsPerSecond(
                isUac2 = true, bInterval = 4, sampleRate = 48000, bytesPerFrame = 8, maxPacketSize = 392
            ),
            0.001
        )

        // Rare UAC 1.0 High-Speed device whose maxPacketSize only fits 125us microframes -> 8000 pps
        assertEquals(
            8000.0,
            UsbAudioDescriptorParser.computePacketsPerSecond(
                isUac2 = false, bInterval = 1, sampleRate = 48000, bytesPerFrame = 4, maxPacketSize = 48
            ),
            0.001
        )
    }
}
