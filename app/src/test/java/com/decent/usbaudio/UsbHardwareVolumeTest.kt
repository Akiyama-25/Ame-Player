package com.decent.usbaudio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbHardwareVolumeTest {

    @Test
    fun encodesAndDecodesQ88DbValues() {
        // 0.0 dB -> 0x0000
        assertEquals(0.toShort(), UsbHardwareVolumeHelper.encodeDbToQ88(0.0f))
        assertEquals(0.0f, UsbHardwareVolumeHelper.decodeQ88ToDb(0), 0.0001f)
        assertArrayEquals(byteArrayOf(0x00, 0x00), UsbHardwareVolumeHelper.encodeDbToQ88Le(0.0f))

        // -20.5 dB -> -5248 (0xEB80) -> LE [0x80, 0xEB]
        val encNeg = UsbHardwareVolumeHelper.encodeDbToQ88Le(-20.5f)
        assertEquals(-20.5f, UsbHardwareVolumeHelper.decodeQ88LeToDb(encNeg), 0.005f)

        // +3.25 dB -> 832 (0x0340)
        val encPos = UsbHardwareVolumeHelper.encodeDbToQ88Le(3.25f)
        assertEquals(3.25f, UsbHardwareVolumeHelper.decodeQ88LeToDb(encPos), 0.005f)

        // -64.0 dB -> 0xC000
        val raw64 = 0xC000.toShort()
        assertEquals(-64.0f, UsbHardwareVolumeHelper.decodeQ88ToDb(raw64), 0.0001f)

        // UAC silence sentinel 0x8000 (-32768) -> -128.0 dB
        assertEquals(-128.0f, UsbHardwareVolumeHelper.decodeQ88ToDb(Short.MIN_VALUE), 0.0001f)

        // Clamping extreme values to Short range
        assertEquals(Short.MAX_VALUE, UsbHardwareVolumeHelper.encodeDbToQ88(200.0f))
        assertEquals(Short.MIN_VALUE, UsbHardwareVolumeHelper.encodeDbToQ88(-200.0f))
    }

    @Test
    fun parsesSingleAndMultipleSubrangeUac2RangePayloads() {
        // Single subrange: num=1, min=-60.0 dB, max=0.0 dB, res=0.5 dB
        val minLe = UsbHardwareVolumeHelper.encodeDbToQ88Le(-60.0f)
        val maxLe = UsbHardwareVolumeHelper.encodeDbToQ88Le(0.0f)
        val resLe = UsbHardwareVolumeHelper.encodeDbToQ88Le(0.5f)
        val singlePayload = byteArrayOf(
            0x01, 0x00,
            minLe[0], minLe[1],
            maxLe[0], maxLe[1],
            resLe[0], resLe[1]
        )

        val single = UsbHardwareVolumeHelper.parseUac2Range(singlePayload)
        assertNotNull(single)
        assertEquals(-60.0f, single!!.first, 0.01f)
        assertEquals(0.0f, single.second, 0.01f)
        assertEquals(0.5f, single.third, 0.01f)

        // Multiple subranges: [-64..-16 step 1.0] and [-16..0 step 0.25]
        val m1 = UsbHardwareVolumeHelper.encodeDbToQ88Le(-64.0f)
        val x1 = UsbHardwareVolumeHelper.encodeDbToQ88Le(-16.0f)
        val r1 = UsbHardwareVolumeHelper.encodeDbToQ88Le(1.0f)
        val m2 = UsbHardwareVolumeHelper.encodeDbToQ88Le(-16.0f)
        val x2 = UsbHardwareVolumeHelper.encodeDbToQ88Le(0.0f)
        val r2 = UsbHardwareVolumeHelper.encodeDbToQ88Le(0.25f)
        val multiPayload = byteArrayOf(
            0x02, 0x00,
            m1[0], m1[1], x1[0], x1[1], r1[0], r1[1],
            m2[0], m2[1], x2[0], x2[1], r2[0], r2[1]
        )

        val multi = UsbHardwareVolumeHelper.parseUac2Range(multiPayload)
        assertNotNull(multi)
        assertEquals(-64.0f, multi!!.first, 0.01f)
        assertEquals(0.0f, multi.second, 0.01f)
        assertEquals(0.25f, multi.third, 0.01f)
    }

    @Test
    fun rejectsMalformedUac2RangePayloads() {
        assertNull(UsbHardwareVolumeHelper.parseUac2Range(byteArrayOf()))
        assertNull(UsbHardwareVolumeHelper.parseUac2Range(byteArrayOf(0x01, 0x00, 0x00, 0x00)))
        assertNull(
            UsbHardwareVolumeHelper.parseUac2Range(
                byteArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00)
            )
        )
        // Declared 1 subrange, bytesRead truncated to 6
        val buf = ByteArray(16)
        buf[0] = 0x01
        assertNull(UsbHardwareVolumeHelper.parseUac2Range(buf, bytesRead = 6))
    }

    @Test
    fun validatesHardwareVolumeRangeSanity() {
        assertTrue(UsbHardwareVolumeHelper.isValidRange(-60.0f, 0.0f, 0.5f))
        assertTrue(UsbHardwareVolumeHelper.isValidRange(-127.0f, 24.0f, 1.0f))
        assertTrue(UsbHardwareVolumeHelper.isValidRange(-40.0f, 0.0f, 0.0f))

        // Invalid: inverted or equal
        assertFalse(UsbHardwareVolumeHelper.isValidRange(0.0f, -60.0f, 0.5f))
        assertFalse(UsbHardwareVolumeHelper.isValidRange(-10.0f, -10.0f, 0.5f))
        // Invalid: span < 6 dB
        assertFalse(UsbHardwareVolumeHelper.isValidRange(-5.0f, 0.0f, 0.5f))
        // Invalid: minDb < -127 dB (e.g. raw 0x8000 silence sentinel)
        assertFalse(UsbHardwareVolumeHelper.isValidRange(-128.0f, 0.0f, 0.5f))
        // Invalid: maxDb > +24 dB
        assertFalse(UsbHardwareVolumeHelper.isValidRange(-60.0f, 25.0f, 0.5f))
        // Invalid: negative resolution or non-finite
        assertFalse(UsbHardwareVolumeHelper.isValidRange(-60.0f, 0.0f, -0.5f))
        assertFalse(UsbHardwareVolumeHelper.isValidRange(Float.NaN, 0.0f, 0.5f))
    }

    @Test
    fun mapsLinearVolumeToQuantizedDbPerceptually() {
        val range = HardwareVolumeRange(
            minDb = -60.0f,
            maxDb = 0.0f,
            resDb = 0.5f,
            supportsMasterChannel = true,
            supportsStereoChannels = false
        )

        // Mute / near-zero maps to minDb
        assertEquals(-60.0f, UsbHardwareVolumeHelper.volumeToDb(0.0f, range), 0.001f)
        assertEquals(-60.0f, UsbHardwareVolumeHelper.volumeToDb(0.001f, range), 0.001f)

        // Full scale maps to 0 dB
        assertEquals(0.0f, UsbHardwareVolumeHelper.volumeToDb(1.0f, range), 0.001f)
        assertEquals(0.0f, UsbHardwareVolumeHelper.volumeToDb(1.5f, range), 0.001f)

        // Half volume with quadratic curve: 20 * log10(0.25) = -12.041 dB -> quantized to -12.0 dB
        assertEquals(-12.0f, UsbHardwareVolumeHelper.volumeToDb(0.5f, range), 0.001f)

        // Strictly monotonic & quantized to 0.5 dB step
        var prev = -60.0f
        for (i in 1..20) {
            val v = i / 20.0f
            val db = UsbHardwareVolumeHelper.volumeToDb(v, range)
            assertTrue("Expected $db in [-60, 0]", db in -60.0f..0.0f)
            assertTrue("Expected $db >= $prev at v=$v", db >= prev)
            val steps = (db - range.minDb) / range.resDb
            assertEquals("Expected quantization to 0.5 dB at v=$v", kotlin.math.round(steps), steps, 0.001f)
            prev = db
        }

        // DAC with positive maxDb (+6 dB) avoids accidental boost above 0 dB at v=1.0
        val boostRange = HardwareVolumeRange(
            minDb = -60.0f,
            maxDb = 6.0f,
            resDb = 1.0f,
            supportsMasterChannel = true,
            supportsStereoChannels = false
        )
        assertEquals(0.0f, UsbHardwareVolumeHelper.volumeToDb(1.0f, boostRange), 0.001f)
    }
}
