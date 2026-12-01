package Akari.NCM.player.ui

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.data.PlaylistManager
import Akari.NCM.player.data.SearchHistoryManager
import Akari.NCM.player.data.UsbAudioManager
import Akari.NCM.player.data.UserSessionManager
import Akari.NCM.player.player.AmePlayerEngine
import Akari.NCM.player.ui.screen.SearchScreen
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioRecognitionUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var sessionManager: UserSessionManager
    private lateinit var playlistManager: PlaylistManager
    private lateinit var searchHistoryManager: SearchHistoryManager
    private lateinit var ncmApi: NcmApi
    private lateinit var usbAudioManager: UsbAudioManager
    private lateinit var playerEngine: AmePlayerEngine

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("ame_search_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "custom_playlists.json").delete()

        sessionManager = UserSessionManager(context)
        sessionManager.clearSession()
        ncmApi = NcmApi(sessionManager)
        playlistManager = PlaylistManager(context)
        searchHistoryManager = SearchHistoryManager(context)
        usbAudioManager = UsbAudioManager(context)
        playerEngine = AmePlayerEngine(context, ncmApi, usbAudioManager, sessionManager)
    }

    @Test
    fun testSearchScreen_opensAudioRecognitionAndSwitchesAllThreeModes() {
        composeTestRule.setContent {
            SearchScreen(
                playerState = playerEngine,
                playerController = playerEngine,
                ncmApi = ncmApi,
                playlistManager = playlistManager,
                searchHistoryManager = searchHistoryManager,
                initialQuery = "",
                onBack = {},
                onSongActionClick = { _, _ -> }
            )
        }

        // Entry points inside SearchScreen
        composeTestRule.onNodeWithTag("search_recognition_topbar_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("search_recognition_entry_card").assertIsDisplayed()

        // Navigate into AudioRecognitionScreen
        composeTestRule.onNodeWithTag("search_recognition_entry_card").performClick()
        composeTestRule.waitForIdle()

        // All three source modes should be visible
        composeTestRule.onNodeWithTag("recognition_mode_microphone").assertIsDisplayed()
        composeTestRule.onNodeWithTag("recognition_mode_internal_playback").assertIsDisplayed()
        composeTestRule.onNodeWithTag("recognition_mode_media_file").assertIsDisplayed()
        composeTestRule.onNodeWithTag("recognition_live_action_btn").assertIsDisplayed()

        // Switch to Internal Playback mode
        composeTestRule.onNodeWithTag("recognition_mode_internal_playback").performClick()
        composeTestRule.onNodeWithText("点击开始捕获设备内正在播放的音频").assertIsDisplayed()

        // Switch to Audio/Video File mode
        composeTestRule.onNodeWithTag("recognition_mode_media_file").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("recognition_pick_media_btn").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("选择音频或视频文件").assertIsDisplayed()

        // Navigate back to SearchScreen
        composeTestRule.onNodeWithTag("recognition_back_btn").performClick()
        composeTestRule.onNodeWithTag("search_recognition_entry_card").assertIsDisplayed()
    }
}
