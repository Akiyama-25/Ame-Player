package Akari.NCM.player.core.comment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentParserTest {

    @Test
    fun sortTypeComputesExactCursors() {
        assertEquals("0", CommentSortType.RECOMMEND.cursorFor(1, 20, null))
        assertEquals("40", CommentSortType.RECOMMEND.cursorFor(3, 20, "ignored"))

        assertEquals("normalHot#0", CommentSortType.HOT.cursorFor(1, 20, null))
        assertEquals("normalHot#20", CommentSortType.HOT.cursorFor(2, 20, null))

        assertEquals("0", CommentSortType.LATEST.cursorFor(1, 20, "1700000000"))
        assertEquals("1700000000", CommentSortType.LATEST.cursorFor(2, 20, "1700000000"))
    }

    @Test
    fun parsesCommentsV2FiltersAiBannerAndGuardsStalledLatestCursor() {
        val raw = """
            {
              "code": 200,
              "data": {
                "totalCount": 520,
                "hasMore": true,
                "cursor": "1735000000000",
                "comments": [
                  {
                    "commentId": 1,
                    "content": "AI 锐评",
                    "aiCommentLabel": "AI",
                    "user": { "userId": 10, "nickname": "AI" }
                  },
                  {
                    "commentId": 2002,
                    "content": "前奏 00:45 太好听了",
                    "time": 1735000000000,
                    "timeStr": "昨天 21:00",
                    "likedCount": 128,
                    "liked": true,
                    "ipLocation": { "location": "上海" },
                    "showFloorComment": { "replyCount": 7 },
                    "user": { "userId": 777, "nickname": "Akari", "avatarUrl": "http://example.com/u.jpg", "vipType": 11 }
                  }
                ]
              }
            }
        """.trimIndent()

        val page = CommentParser.parseCommentsV2(
            raw = raw,
            sortType = CommentSortType.LATEST,
            currentUserId = 777L,
            previousCursor = "0"
        )
        assertEquals(520, page.totalCount)
        assertEquals(1, page.comments.size)
        assertEquals(2002L, page.comments[0].commentId)
        assertTrue(page.comments[0].isOwner)
        assertTrue(page.comments[0].liked)
        assertEquals(7, page.comments[0].replyCount)
        assertEquals("上海", page.comments[0].ipLocation)
        assertEquals("https://example.com/u.jpg", page.comments[0].user.avatarUrl)
        assertTrue(page.hasMore)

        // If the server returns the exact same cursor as previousCursor under LATEST, stall guard sets hasMore=false
        val stalledPage = CommentParser.parseCommentsV2(
            raw = raw,
            sortType = CommentSortType.LATEST,
            currentUserId = 777L,
            previousCursor = "1735000000000"
        )
        assertFalse(stalledPage.hasMore)
    }

    @Test
    fun parsesFloorCommentsAndActionResponses() {
        val floorJson = """
            {
              "code": 200,
              "data": {
                "totalCount": 2,
                "hasMore": false,
                "time": 1735000005000,
                "ownerComment": {
                  "commentId": 500,
                  "content": "主楼评论",
                  "user": { "userId": 1, "nickname": "楼主" }
                },
                "comments": [
                  {
                    "commentId": 501,
                    "content": "赞同",
                    "time": 1735000005000,
                    "user": { "userId": 2, "nickname": "听友" },
                    "beReplied": [
                      { "beRepliedCommentId": 500, "status": -5, "content": "", "user": { "nickname": "楼主" } }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val floor = CommentParser.parseFloorComments(floorJson, currentUserId = 2L)
        assertEquals(500L, floor.ownerComment?.commentId)
        assertEquals(1, floor.comments.size)
        assertTrue(floor.comments[0].isOwner)
        assertTrue(floor.comments[0].beReplied[0].isDeleted)
        assertEquals("该评论已删除", floor.comments[0].beReplied[0].content)

        val addOk = CommentParser.parseActionResponse("""{"code":200,"comment":{"commentId":901,"content":"测试","user":{"userId":2,"nickname":"Me"}}}""", currentUserId = 2L)
        assertTrue(addOk.isSuccess)
        assertEquals(901L, addOk.getOrNull()?.commentId)

        val addRisk = CommentParser.parseActionResponse("""{"code":-460}""")
        assertTrue(addRisk.isFailure)
        assertTrue(addRisk.exceptionOrNull()?.message?.contains("风控") == true)
    }

    @Test
    fun extractsValidSeekTimestampsOnly() {
        val matches = CommentHelpers.extractTimestamps("前奏 0:32 和副歌 02:15 很惊艳，但 01:75 不是合法时间")
        assertEquals(2, matches.size)
        assertEquals(32_000L, matches[0].positionMs)
        assertEquals(135_000L, matches[1].positionMs)
    }
}
