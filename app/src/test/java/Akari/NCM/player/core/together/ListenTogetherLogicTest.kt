package Akari.NCM.player.core.together

import Akari.NCM.player.api.NcmListenTogetherApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenTogetherLogicTest {

    @Test
    fun parseDunCheckTokenV3_validAndInvalidResponses() {
        val valid = """null([200,0,"yd_v3_token_abc123XYZ"])"""
        assertEquals("yd_v3_token_abc123XYZ", ListenTogetherLinkParser.parseDunCheckTokenV3(valid))

        val errorCode = """null([400,0,"should_ignore"])"""
        assertNull(ListenTogetherLinkParser.parseDunCheckTokenV3(errorCode))

        assertNull(ListenTogetherLinkParser.parseDunCheckTokenV3("invalid body"))
    }

    @Test
    fun parseInviteOrRoomInput_doubleEncodedInboxNativeUrl() {
        val doubleEncoded =
            "orpheus%253A%252F%252Fnm%252FlistenTogether%252Fjoin%253FroomId%253D8492017%2526inviterId%253D123456"
        val parsed = ListenTogetherLinkParser.parseInviteOrRoomInput(doubleEncoded)
        assertNotNull(parsed)
        assertEquals("8492017", parsed?.roomId)
        assertEquals("123456", parsed?.inviterId)
        assertEquals(ListenTogetherRoomKind.DUO, parsed?.kind)
    }

    @Test
    fun parseInviteOrRoomInput_multiShareLinkAndRejectFollowListen() {
        val multiUrl =
            "https://st.music.163.com/listen-together/multishare/index.html?roomId=multi_room_99&inviterUid=778899&isFLT=false"
        val parsed = ListenTogetherLinkParser.parseInviteOrRoomInput(multiUrl)
        assertNotNull(parsed)
        assertEquals("multi_room_99", parsed?.roomId)
        assertEquals("778899", parsed?.inviterId)
        assertEquals(ListenTogetherRoomKind.MULTI, parsed?.kind)

        val followListenUrl =
            "https://st.music.163.com/listen-together/multishare/index.html?roomId=flt_12&inviterUid=778899&isFLT=true"
        assertNull(ListenTogetherLinkParser.parseInviteOrRoomInput(followListenUrl))
    }

    @Test
    fun parseInviteOrRoomInput_plainRoomIdRespectsFallbackKind() {
        val parsed = ListenTogetherLinkParser.parseInviteOrRoomInput(
            rawInput = "99887766",
            fallbackKind = ListenTogetherRoomKind.DUO
        )
        assertNotNull(parsed)
        assertEquals("99887766", parsed?.roomId)
        assertEquals(ListenTogetherRoomKind.DUO, parsed?.kind)
    }

    @Test
    fun parseInboxInviteMessage_extractsType23Card() {
        val msgJson = """
            {
              "type": 23,
              "generalMsg": {
                "nativeUrl": "orpheus%253A%252F%252Fnm%252FlistenTogether%252Fjoin%253FroomId%253D665544%2526inviterId%253D202501"
              }
            }
        """.trimIndent()
        val invite = NcmListenTogetherApi.parseInboxInviteMessage(
            rawMsgJson = msgJson,
            senderUid = 202501L,
            senderName = "千早",
            senderAvatar = "https://example.com/a.jpg",
            msgTimeMs = 1700000000000L
        )
        assertNotNull(invite)
        assertEquals("665544", invite?.roomId)
        assertEquals("202501", invite?.inviterId)
        assertEquals("千早", invite?.inviterName)
        assertEquals(ListenTogetherRoomKind.DUO, invite?.kind)
    }

    @Test
    fun syncPolicy_estimatesTargetPositionAndRespectsUsbBitPerfectThreshold() {
        val estPlaying = ListenTogetherSyncPolicy.estimateTargetPositionMs(
            anchorPositionMs = 30_000L,
            anchorElapsedMs = 10_000L,
            nowElapsedMs = 12_500L,
            isPlaying = true,
            durationMs = 200_000L
        )
        assertEquals(32_500L, estPlaying)

        val estPaused = ListenTogetherSyncPolicy.estimateTargetPositionMs(
            anchorPositionMs = 30_000L,
            anchorElapsedMs = 10_000L,
            nowElapsedMs = 15_000L,
            isPlaying = false,
            durationMs = 200_000L
        )
        assertEquals(30_000L, estPaused)

        // 1800ms 偏差：普通模式应硬对齐，USB 独占 Bit-Perfect 模式（阈值 2200ms）应保持不中断
        val normalDecision = ListenTogetherSyncPolicy.evaluateDriftCorrection(
            localPositionMs = 10_000L,
            targetPositionMs = 11_800L,
            isUsbBitPerfect = false,
            nowElapsedMs = 20_000L,
            lastSeekElapsedMs = 0L
        )
        assertTrue(normalDecision is DriftCorrectionAction.HardSeek)
        assertEquals(11_800L, (normalDecision as DriftCorrectionAction.HardSeek).targetPositionMs)

        val usbDecision = ListenTogetherSyncPolicy.evaluateDriftCorrection(
            localPositionMs = 10_000L,
            targetPositionMs = 11_800L,
            isUsbBitPerfect = true,
            nowElapsedMs = 20_000L,
            lastSeekElapsedMs = 0L
        )
        assertEquals(DriftCorrectionAction.None, usbDecision)

        // 冷却时间内不重复硬对齐
        val cooldownDecision = ListenTogetherSyncPolicy.evaluateDriftCorrection(
            localPositionMs = 10_000L,
            targetPositionMs = 15_000L,
            isUsbBitPerfect = false,
            nowElapsedMs = 22_000L,
            lastSeekElapsedMs = 20_500L
        )
        assertEquals(DriftCorrectionAction.None, cooldownDecision)
    }

    @Test
    fun uiState_buildsExpectedOfficialShareUrls() {
        val duo = ListenTogetherUiState(
            roomId = "12345",
            roomKind = ListenTogetherRoomKind.DUO,
            selfUserId = 999L
        )
        assertEquals(
            "https://st.music.163.com/listen-together/share/?roomId=12345&inviterId=999",
            duo.buildShareUrl()
        )

        val multi = ListenTogetherUiState(
            roomId = "m_678",
            roomKind = ListenTogetherRoomKind.MULTI,
            selfUserId = 999L
        )
        assertEquals(
            "https://st.music.163.com/listen-together/multishare/index.html?roomId=m_678&inviterUid=999&isFLT=false",
            multi.buildShareUrl()
        )
    }
}
