package Akari.NCM.player.core.wiki

import Akari.NCM.player.core.PlayableMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SongWikiParserTest {

    @Test
    fun parsesFullWikiBlocksIncludingMemorySimilarSongsAndRelatedPlaylists() {
        val json = """
            {
              "code": 200,
              "data": {
                "blocks": [
                  {
                    "code": "SONG_PLAY_ABOUT_SONG_BASIC",
                    "creatives": [
                      {
                        "creativeType": "songTag",
                        "resources": [
                          { "uiElement": { "mainTitle": { "title": "流行" } } },
                          { "uiElement": { "mainTitle": { "title": "华语流行" } } }
                        ]
                      },
                      {
                        "creativeType": "songBizTag",
                        "resources": [
                          { "uiElement": { "mainTitle": { "title": "治愈" } } }
                        ]
                      },
                      {
                        "creativeType": "language",
                        "uiElement": { "textLinks": [ { "text": "国语" } ] }
                      },
                      {
                        "creativeType": "bpm",
                        "uiElement": { "textLinks": [ { "text": "124" } ] }
                      },
                      {
                        "creativeType": "songAward",
                        "uiElement": { "buttons": [ { "text": "2项" } ] },
                        "resources": [
                          { "uiElement": { "mainTitle": { "title": "年度十大金曲" }, "subTitle": { "title": "2024" } } }
                        ]
                      },
                      {
                        "creativeType": "entertainment",
                        "resources": [
                          { "uiElement": { "mainTitle": { "title": "动画主题曲" } } }
                        ]
                      }
                    ]
                  },
                  {
                    "code": "SONG_PLAY_ABOUT_MUSIC_MEMORY",
                    "creatives": [
                      {
                        "resources": [
                          {
                            "resourceType": "FIRST_LISTEN",
                            "resourceExt": {
                              "musicFirstListenDto": { "date": "2025.08.06 22:39", "season": "夏末", "period": "深夜" }
                            }
                          },
                          {
                            "resourceType": "TOTAL_PLAY",
                            "resourceExt": {
                              "musicTotalPlayDto": { "playCount": 42, "text": "如同看了3600字的诗" }
                            }
                          }
                        ]
                      }
                    ]
                  },
                  {
                    "code": "SONG_PLAY_ABOUT_SIMILAR_SONG",
                    "creatives": [
                      {
                        "resources": [
                          {
                            "resourceType": "SONG",
                            "resourceId": 1001,
                            "valid": true,
                            "uiElement": {
                              "mainTitle": { "title": "相似曲目A" },
                              "subTitle": { "title": "歌手A" },
                              "images": [ { "imageUrl": "http://example.com/a.jpg" } ]
                            }
                          },
                          {
                            "resourceType": "SONG",
                            "resourceId": 1002,
                            "valid": false,
                            "uiElement": { "mainTitle": { "title": "无效曲目" } }
                          }
                        ]
                      }
                    ]
                  },
                  {
                    "code": "SONG_PLAY_ABOUT_RELATED_PLAYLIST",
                    "creatives": [
                      {
                        "resources": [
                          {
                            "resourceType": "PLAYLIST",
                            "resourceId": 8801,
                            "uiElement": {
                              "mainTitle": { "title": "深夜歌单" },
                              "images": [ { "imageUrl": "http://example.com/pl.jpg" } ]
                            },
                            "resourceExt": { "playCount": 98765 }
                          }
                        ]
                      }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val parsed = SongWikiParser.parseWikiBlockPage(json)
        assertNotNull(parsed)
        assertEquals(listOf("流行", "华语流行"), parsed!!.genres)
        assertEquals(listOf("治愈"), parsed.tags)
        assertEquals("国语", parsed.language)
        assertEquals(124, parsed.bpm)
        assertEquals("2项", parsed.awardTotalText)
        assertEquals(listOf("年度十大金曲 · 2024"), parsed.awards)
        assertEquals(listOf("动画主题曲"), parsed.appearances)
        assertEquals("2025.08.06 22:39", parsed.musicMemory?.firstListenDate)
        assertEquals(42, parsed.musicMemory?.playCount)
        assertEquals(1, parsed.similarSongs.size)
        assertEquals(1001L, parsed.similarSongs[0].songId)
        assertEquals("https://example.com/a.jpg", parsed.similarSongs[0].coverUrl)
        assertEquals(1, parsed.relatedPlaylists.size)
        assertEquals(8801L, parsed.relatedPlaylists[0].playlistId)
        assertEquals(98765L, parsed.relatedPlaylists[0].playCount)
    }

    @Test
    fun returnsNullWhenNoWikiBlocksPresent() {
        val json = """{"code":200,"data":{"blocks":[]}}"""
        assertNull(SongWikiParser.parseWikiBlockPage(json))
    }

    @Test
    fun parsesCreatorsAndChorus() {
        val creatorsJson = """
            {
              "code": 200,
              "data": {
                "songCreatorsRoleVos": [
                  { "roleName": "作词", "creatorMetaVOS": [ { "artistName": "林夕" } ] },
                  { "roleName": "作曲", "creatorMetaVOS": [ { "artistName": "陈奕迅" }, { "artistName": "陈奕迅" } ] }
                ]
              }
            }
        """.trimIndent()
        val roles = SongWikiParser.parseCreators(creatorsJson)
        assertEquals(2, roles.size)
        assertEquals("作词", roles[0].roleName)
        assertEquals(listOf("陈奕迅"), roles[1].names)

        val chorusJson = """{"code":200,"chorus":[{"id":123,"startTime":55000,"endTime":92000}]}"""
        val chorus = SongWikiParser.parseChorus(chorusJson)
        assertEquals(55000L to 92000L, chorus)
    }

    @Test
    fun rejectsUnmatchedCloudTrackAndNonNumericLocalId() {
        val matchedOnline = PlayableMedia.Online(id = "186016", title = "A", artist = "B", album = "C")
        val unmatchedCloud = PlayableMedia.Online(
            id = "99999",
            title = "Private",
            artist = "Me",
            album = "",
            isCloudDrive = true,
            isCloudUnmatched = true,
            cloudFileId = 99999L
        )
        val matchedLocal = PlayableMedia.LocalNcm(id = "186016", title = "A", artist = "B", album = "C", uri = "file:///a.flac")
        val unmatchedLocal = PlayableMedia.LocalNcm(id = "local_abc", title = "A", artist = "B", album = "C", uri = "file:///a.flac")

        assertEquals(186016L, resolveNeteaseSongIdForWikiOrComments(matchedOnline))
        assertNull(resolveNeteaseSongIdForWikiOrComments(unmatchedCloud))
        assertEquals(186016L, resolveNeteaseSongIdForWikiOrComments(matchedLocal))
        assertNull(resolveNeteaseSongIdForWikiOrComments(unmatchedLocal))
        assertTrue(resolveNeteaseSongIdForWikiOrComments(null) == null)
    }
}
