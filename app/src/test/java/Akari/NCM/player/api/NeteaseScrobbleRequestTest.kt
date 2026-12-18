package Akari.NCM.player.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeteaseScrobbleRequestTest {

    @Test
    fun `deviceName strips control characters and falls back to AmePlayer`() {
        assertEquals("AmePlayer", neteaseScrobbleDeviceName(" \n\t "))
        assertEquals("Xiaomi 14", neteaseScrobbleDeviceName("Xiaomi 14\n"))
        assertTrue(neteaseScrobbleDeviceName("A".repeat(50)).length == 32)
    }

    @Test
    fun `deviceId is deterministic per account and device name`() {
        val a1 = neteaseScrobbleDeviceId("token-a", "Xiaomi 14")
        val a2 = neteaseScrobbleDeviceId("token-a", "Xiaomi 14")
        val b = neteaseScrobbleDeviceId("token-a", "Pixel 10")
        val c = neteaseScrobbleDeviceId("token-b", "Xiaomi 14")

        assertEquals(32, a1.length)
        assertEquals(a1, a2)
        assertNotEquals(a1, b)
        assertNotEquals(a1, c)
    }

    @Test
    fun `identity parses cookie string and rejects missing MUSIC_U`() {
        assertNull(NeteaseScrobbleIdentity.fromCookieString("__csrf=abc", "Xiaomi 14"))
        val id = NeteaseScrobbleIdentity.fromCookieString("MUSIC_U=secret123; __csrf=csrf456", "Xiaomi 14")
        assertNotNull(id)
        assertEquals("secret123", id!!.musicU)
        assertEquals("csrf456", id.csrf)
        assertEquals("Xiaomi 14", id.deviceName)
    }

    @Test
    fun `buildNeteaseScrobbleRecords produces plv then pld with clamped duration`() {
        val records = buildNeteaseScrobbleRecords(
            scrobble = NeteaseScrobble(songId = 1974443814L, listenedSec = 180L, durationSec = 210L, completed = true),
            nowSec = 1766000000L
        )
        assertEquals(2, records.size)
        assertTrue(records[0].startsWith("1766000000\u0001_plv\u0001"))
        assertTrue(records[0].contains("\"app_mode\":2"))
        assertTrue(records[1].startsWith("1766000000\u0001_pld\u0001"))
        assertTrue(records[1].contains("\"time\":180"))
        assertTrue(records[1].contains("\"end\":\"playend\""))
    }

    @Test
    fun `neteaseClientLogAccepted requires both code 200 and matching filename`() {
        assertTrue(
            neteaseClientLogAccepted(
                """{"code":200,"data":{"successfiles":["op_12345_0_99"]}}""",
                "op_12345_0_99"
            )
        )
        assertFalse(
            neteaseClientLogAccepted(
                """{"code":200,"data":{"successfiles":["op_other"]}}""",
                "op_12345_0_99"
            )
        )
        assertFalse(
            neteaseClientLogAccepted(
                """{"code":400,"data":{"successfiles":["op_12345_0_99"]}}""",
                "op_12345_0_99"
            )
        )
    }

    @Test
    fun `cookie header encodes non-ascii device name while keeping raw separators`() {
        val id = NeteaseScrobbleIdentity("token", emptyMap(), "小米 14")
        val profile = buildNeteaseClientLogProfile(id, 1766000000000L)
        val header = neteaseClientLogCookieHeader(profile)
        assertTrue(header.contains("mode=%E5%B0%8F%E7%B1%B3%2014"))
        assertTrue(header.contains("_ntes_nnid=,"))
        assertTrue(header.contains("__remember_me=true"))
    }
}
