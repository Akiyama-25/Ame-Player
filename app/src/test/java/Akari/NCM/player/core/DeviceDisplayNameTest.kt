package Akari.NCM.player.core

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceDisplayNameTest {

    @Test
    fun `prefers system device name when present`() {
        assertEquals("Xiaomi 14", deviceDisplayName("  Xiaomi 14  ", "Xiaomi", "23127PN0CG"))
    }

    @Test
    fun `combines manufacturer and model when settings name is blank`() {
        assertEquals("Xiaomi 23127PN0CG", deviceDisplayName("  ", "xiaomi", "23127PN0CG"))
    }

    @Test
    fun `does not duplicate manufacturer prefix in model`() {
        assertEquals("Pixel 10 Pro", deviceDisplayName(null, "Pixel", "Pixel 10 Pro"))
    }
}
