package Akari.NCM.player.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NcmMvApiParsingTest {

    private val api = NcmApi(sessionManager = null)

    @Test
    fun parseMvDetailJson_handlesArrayBrsFormat() {
        val raw = """
            {
              "code": 200,
              "data": {
                "id": 14651234,
                "name": "Test MV",
                "artistName": "Akiyama",
                "artistId": 42,
                "cover": "https://example.com/mv.jpg",
                "duration": 215000,
                "playCount": 123456,
                "publishTime": "2026-01-01",
                "desc": "Official MV",
                "brs": [
                  {"size": 1000, "br": 480},
                  {"size": 3000, "br": 1080},
                  {"size": 2000, "br": 720}
                ]
              }
            }
        """.trimIndent()
        val detail = api.parseMvDetailJson(Json.parseToJsonElement(raw).jsonObject)
        assertNotNull(detail)
        assertEquals(14651234L, detail!!.id)
        assertEquals("Test MV", detail.name)
        assertEquals("Akiyama", detail.artistName)
        assertEquals(listOf(1080, 720, 480), detail.availableResolutions)
    }

    @Test
    fun parseMvDetailJson_handlesObjectBrsFormat() {
        val raw = """
            {
              "data": {
                "id": 5566,
                "name": "Obj Brs MV",
                "artists": [{"id": 1, "name": "A"}, {"id": 2, "name": "B"}],
                "brs": {"240": "http://a", "720": "http://b"}
              }
            }
        """.trimIndent()
        val detail = api.parseMvDetailJson(Json.parseToJsonElement(raw).jsonObject)
        assertNotNull(detail)
        assertEquals("A/B", detail!!.artistName)
        assertEquals(listOf(720, 240), detail.availableResolutions)
    }

    @Test
    fun parseMvUrlJson_parsesValidStreamAndRejectsEmptyUrl() {
        val valid = """{"code":200,"data":{"id":1001,"url":"https://cdn.example.com/mv.mp4","r":1080,"size":4200000,"fee":0}}"""
        val parsed = api.parseMvUrlJson(1001L, 720, Json.parseToJsonElement(valid).jsonObject)
        assertNotNull(parsed)
        assertEquals(1080, parsed!!.resolution)
        assertEquals("https://cdn.example.com/mv.mp4", parsed.url)

        val empty = """{"code":200,"data":{"id":1001,"url":"","r":1080}}"""
        assertNull(api.parseMvUrlJson(1001L, 1080, Json.parseToJsonElement(empty).jsonObject))
    }

    @Test
    fun parseSimiMvsAndDynamicCoverJson_parseCorrectly() {
        val simi = """
            {
              "code": 200,
              "mvs": [
                {"id": 11, "name": "MV 1", "artistName": "Art 1", "duration": 180000},
                {"id": 22, "name": "MV 2", "artistName": "Art 2", "duration": 200000}
              ]
            }
        """.trimIndent()
        val list = api.parseSimiMvsJson(Json.parseToJsonElement(simi).jsonObject)
        assertEquals(2, list.size)
        assertEquals(11L, list[0].id)
        assertEquals("MV 2", list[1].name)

        val coverJson = """{"code":200,"data":{"videoPlayUrl":"https://cdn.example.com/canvas.mp4","duration":8000}}"""
        val cover = api.parseSongDynamicCoverJson("999", Json.parseToJsonElement(coverJson).jsonObject)
        assertNotNull(cover)
        assertEquals("999", cover!!.songId)
        assertEquals("https://cdn.example.com/canvas.mp4", cover.videoUrl)
        assertEquals(8000L, cover.durationMs)
    }
}
