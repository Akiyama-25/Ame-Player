package Akari.NCM.player.api

import kotlinx.coroutines.runBlocking
import okhttp3.MultipartBody
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.security.SecureRandom

class NeteaseScrobbleUploaderTest {

    @Test
    fun `upload names device once then uploads plv and pld sequentially`() = runBlocking {
        val requests = mutableListOf<Request>()
        val uploader = NeteaseScrobbleUploader(
            naming = NeteaseScrobbleDeviceNaming(),
            clock = { 1766000000000L },
            random = SecureRandom.getInstance("SHA1PRNG").apply { setSeed(1L) }
        )
        val identity = NeteaseScrobbleIdentity("music-u", mapOf("__csrf" to "csrf1"), "Xiaomi 14")
        val scrobble = NeteaseScrobble(songId = 123456L, listenedSec = 95L, durationSec = 200L, completed = false)

        val execute: suspend (Request) -> String = { req ->
            requests.add(req)
            if (req.url.toString() == NETEASE_DEVICE_NAME_URL) {
                """{"code":200}"""
            } else {
                val multipart = req.body as MultipartBody
                val fileName = multipart.part(0).headers?.get("Content-Disposition")
                    ?.substringAfter("filename=\"")
                    ?.substringBefore("\"")
                    .orEmpty()
                """{"code":200,"data":{"successfiles":["$fileName"]}}"""
            }
        }

        uploader.upload(identity, scrobble, execute)
        assertEquals(3, requests.size)
        assertEquals(NETEASE_DEVICE_NAME_URL, requests[0].url.toString())
        assertEquals(NETEASE_CLIENT_LOG_UPLOAD_URL, requests[1].url.toString())
        assertEquals(NETEASE_CLIENT_LOG_UPLOAD_URL, requests[2].url.toString())

        // Second upload for the same device skips device naming
        uploader.upload(identity, scrobble, execute)
        assertEquals(5, requests.size)
        assertEquals(NETEASE_CLIENT_LOG_UPLOAD_URL, requests[3].url.toString())
        assertEquals(NETEASE_CLIENT_LOG_UPLOAD_URL, requests[4].url.toString())
    }

    @Test
    fun `upload falls back to music_163_com when clientlog3 throws IOException`() = runBlocking {
        val urls = mutableListOf<String>()
        val uploader = NeteaseScrobbleUploader(
            naming = NeteaseScrobbleDeviceNaming().apply {
                val id = NeteaseScrobbleIdentity("music-u", emptyMap(), "Xiaomi 14")
                record(id.deviceId, true, 1766000000000L)
            },
            clock = { 1766000000000L }
        )
        val identity = NeteaseScrobbleIdentity("music-u", emptyMap(), "Xiaomi 14")
        val scrobble = NeteaseScrobble(songId = 123456L, listenedSec = 100L, durationSec = 100L, completed = true)

        uploader.upload(identity, scrobble) { req ->
            urls.add(req.url.toString())
            if (req.url.toString() == NETEASE_CLIENT_LOG_UPLOAD_URL) {
                throw IOException("connection reset")
            }
            val multipart = req.body as MultipartBody
            val fileName = multipart.part(0).headers?.get("Content-Disposition")
                ?.substringAfter("filename=\"")
                ?.substringBefore("\"")
                .orEmpty()
            """{"code":200,"data":{"successfiles":["$fileName"]}}"""
        }

        assertEquals(
            listOf(
                NETEASE_CLIENT_LOG_UPLOAD_URL,
                NETEASE_CLIENT_LOG_FALLBACK_UPLOAD_URL,
                NETEASE_CLIENT_LOG_UPLOAD_URL,
                NETEASE_CLIENT_LOG_FALLBACK_UPLOAD_URL
            ),
            urls
        )
    }

    @Test
    fun `upload throws IOException when successfiles does not acknowledge filename`() = runBlocking {
        val uploader = NeteaseScrobbleUploader(
            naming = NeteaseScrobbleDeviceNaming(),
            clock = { 1766000000000L }
        )
        val identity = NeteaseScrobbleIdentity("music-u", emptyMap(), "Xiaomi 14")
        val scrobble = NeteaseScrobble(songId = 123456L, listenedSec = 60L, durationSec = 120L, completed = false)

        try {
            uploader.upload(identity, scrobble) { req ->
                if (req.url.toString() == NETEASE_DEVICE_NAME_URL) {
                    """{"code":200}"""
                } else {
                    """{"code":200,"data":{"successfiles":[]}}"""
                }
            }
            fail("Expected IOException when fileName is missing from successfiles")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("not accepted"))
        }
    }
}
