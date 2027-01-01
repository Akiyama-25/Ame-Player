package Akari.NCM.player.ui

import Akari.NCM.player.core.together.ListenTogetherCallbacks
import Akari.NCM.player.core.together.ListenTogetherPhase
import Akari.NCM.player.core.together.ListenTogetherRoomKind
import Akari.NCM.player.core.together.ListenTogetherUiState
import Akari.NCM.player.core.together.MultiQueueTrack
import Akari.NCM.player.core.together.MultiRoomVisibility
import Akari.NCM.player.core.together.PendingListenInvite
import Akari.NCM.player.core.together.RoomMemberBrief
import Akari.NCM.player.ui.component.ListenTogetherQuickCard
import Akari.NCM.player.ui.component.PlayerListenTogetherPill
import Akari.NCM.player.ui.theme.buildPlayerExpressivePalette
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w420dp-h1400dp")
class ListenTogetherQuickCardUiTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private val testPalette = buildPlayerExpressivePalette(
        coverSeedColor = Color(0xFF6D4AFF),
        darkTheme = true,
        blurCoverBackground = true
    )

    @Test
    fun collapsedIdleCard_isMinimalWithoutBadgeOrSubtitle_andExpandsInline() {
        var expanded by mutableStateOf(false)
        var createDuoClicked = false
        var createMultiVis: MultiRoomVisibility? = null

        composeTestRule.setContent {
            MaterialTheme {
                ListenTogetherQuickCard(
                    state = ListenTogetherUiState(
                        isLoggedIn = true,
                        phase = ListenTogetherPhase.IDLE
                    ),
                    callbacks = ListenTogetherCallbacks(
                        onCreateDuoRoom = { createDuoClicked = true },
                        onCreateMultiRoom = { createMultiVis = it }
                    ),
                    expanded = expanded,
                    onToggleExpand = { expanded = !expanded },
                    palette = testPalette,
                    surfaceColor = testPalette.cardSurfaceColor,
                    cardText = testPalette.primaryTextColor,
                    cardSubText = testPalette.secondaryTextColor
                )
            }
        }

        // 收起态极简：仅标题，无多余徽章或副标题
        composeTestRule.onNodeWithText("一起听").assertIsDisplayed()
        assertEquals(0, composeTestRule.onAllNodesWithTag("listen_together_badge").fetchSemanticsNodes().size)
        assertEquals(0, composeTestRule.onAllNodesWithTag("listen_together_subtitle").fetchSemanticsNodes().size)

        // 点击内联展开
        composeTestRule.onNodeWithTag("quick_card_listen_together").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quick_submenu_listen_together").assertIsDisplayed()
        composeTestRule.onNodeWithTag("lt_btn_create_duo").performClick()
        assertTrue(createDuoClicked)

        // 切换到多人标签并建房
        composeTestRule.onNodeWithTag("lt_tab_multi").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("lt_btn_create_multi").performClick()
        assertEquals(MultiRoomVisibility.PUBLIC, createMultiVis)
    }

    @Test
    fun pendingInvite_showsBadgeAndAcceptAction() {
        var acceptedRoomId: String? = null
        val invite = PendingListenInvite(
            roomId = "889900",
            inviterId = "1001",
            inviterName = "千早",
            kind = ListenTogetherRoomKind.DUO
        )

        composeTestRule.setContent {
            MaterialTheme {
                ListenTogetherQuickCard(
                    state = ListenTogetherUiState(
                        isLoggedIn = true,
                        phase = ListenTogetherPhase.IDLE,
                        pendingInvite = invite
                    ),
                    callbacks = ListenTogetherCallbacks(
                        onAcceptInvite = { acceptedRoomId = it.roomId }
                    ),
                    expanded = true,
                    onToggleExpand = {},
                    palette = testPalette,
                    surfaceColor = testPalette.cardSurfaceColor,
                    cardText = testPalette.primaryTextColor,
                    cardSubText = testPalette.secondaryTextColor
                )
            }
        }

        composeTestRule.onNodeWithText("1 条邀请").assertIsDisplayed()
        composeTestRule.onNodeWithText("来自 千早").assertIsDisplayed()
        composeTestRule.onNodeWithText("接受").performClick()
        assertEquals("889900", acceptedRoomId)
    }

    @Test
    fun multiActiveAndTopPill_renderAndTriggerCallbacks() {
        composeTestRule.mainClock.autoAdvance = false
        var pushed = false
        var applauded = false
        var pillClicked = false

        val activeState = ListenTogetherUiState(
            isLoggedIn = true,
            phase = ListenTogetherPhase.MULTI_ACTIVE,
            roomKind = ListenTogetherRoomKind.MULTI,
            roomId = "multi_1",
            multiVisibility = MultiRoomVisibility.PUBLIC,
            onlineCount = 5,
            members = listOf(RoomMemberBrief(1L, "千早")),
            currentRecommenderName = "千早",
            currentApplaudCount = 3,
            multiWaitQueue = listOf(
                MultiQueueTrack(songId = "101", bizId = "b1", title = "碧天伴走", recommenderName = "千早")
            )
        )

        composeTestRule.setContent {
            MaterialTheme {
                androidx.compose.foundation.layout.Column {
                    PlayerListenTogetherPill(
                        state = activeState,
                        palette = testPalette,
                        onClick = { pillClicked = true }
                    )
                    ListenTogetherQuickCard(
                        state = activeState,
                        callbacks = ListenTogetherCallbacks(
                            onPushCurrentSongMulti = { pushed = true },
                            onApplaudCurrentMulti = { applauded = true }
                        ),
                        expanded = true,
                        onToggleExpand = {},
                        palette = testPalette,
                        surfaceColor = testPalette.cardSurfaceColor,
                        cardText = testPalette.primaryTextColor,
                        cardSubText = testPalette.secondaryTextColor
                    )
                }
            }
        }

        composeTestRule.mainClock.advanceTimeBy(400L)
        composeTestRule.onNodeWithTag("player_top_listen_together_pill").performClick()
        assertTrue(pillClicked)

        composeTestRule.onNodeWithTag("lt_btn_multi_push").performClick()
        assertTrue(pushed)

        composeTestRule.onNodeWithTag("lt_btn_multi_applaud").performClick()
        assertTrue(applauded)

        composeTestRule.onNodeWithTag("lt_btn_multi_queue").performClick()
        composeTestRule.mainClock.advanceTimeBy(400L)
        composeTestRule.onNodeWithText("碧天伴走").assertIsDisplayed()
    }
}
