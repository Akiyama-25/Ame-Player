package Akari.NCM.player.ui

import Akari.NCM.player.R
import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.recognition.AudioRecognitionSource
import Akari.NCM.player.core.recognition.RecognizedSongMatch
import Akari.NCM.player.data.PlaylistManager
import Akari.NCM.player.data.recognition.AudioRecognitionLiveNotificationManager
import android.app.Notification
import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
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
        AudioRecognitionLiveNotificationManager.clearCachedResult()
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

    @Test
    fun testAudioRecognitionLiveNotification_recordingMatchingAndResultThumbnail() {
        // 1. Recording phase: red monochrome recording icon + red voiceprint largeIcon + Live Updates extras
        val recNotif = AudioRecognitionLiveNotificationManager.buildRecognizingNotification(
            context = context,
            source = AudioRecognitionSource.MICROPHONE,
            statusText = "正在聆听环境音...",
            isMatching = false,
            elapsedSec = 4f,
            maxDurationSec = 15f
        )
        assertEquals(AudioRecognitionLiveNotificationManager.RECOGNITION_RECORDING_RED, recNotif.color)
        assertEquals(R.drawable.ic_recognition_record, recNotif.smallIcon.resId)
        assertNotNull(recNotif.getLargeIcon())
        assertTrue(recNotif.extras.getBoolean(AudioRecognitionLiveNotificationManager.EXTRA_REQUEST_PROMOTED_ONGOING))
        assertEquals("正在录音", recNotif.extras.getCharSequence(AudioRecognitionLiveNotificationManager.EXTRA_SHORT_CRITICAL_TEXT).toString())
        assertNotNull(recNotif.contentIntent)

        // 2. Matching phase: switches to red monochrome voiceprint icon
        val matchPhaseNotif = AudioRecognitionLiveNotificationManager.buildRecognizingNotification(
            context = context,
            source = AudioRecognitionSource.INTERNAL_PLAYBACK,
            statusText = "正在匹配网易云声纹曲库...",
            isMatching = true
        )
        assertEquals(AudioRecognitionLiveNotificationManager.RECOGNITION_RECORDING_RED, matchPhaseNotif.color)
        assertEquals(R.drawable.ic_recognition_voiceprint, matchPhaseNotif.smallIcon.resId)
        assertEquals("正在识别", matchPhaseNotif.extras.getCharSequence(AudioRecognitionLiveNotificationManager.EXTRA_SHORT_CRITICAL_TEXT).toString())

        // 3. Completed match result: embeds cover bitmap thumbnail, song title & artist, Live Updates extras
        val coverBmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val topMatch = RecognizedSongMatch(
            song = PlayableMedia.Online(
                id = "26000001",
                title = "αterlβus (2025 Remaster)",
                artist = "Aoi",
                album = "αterlβus (2025 Remaster)",
                coverUrl = "https://p1.music.126.net/example.jpg"
            )
        )
        val resultNotif = AudioRecognitionLiveNotificationManager.buildMatchResultNotification(
            context = context,
            topMatch = topMatch,
            totalMatchCount = 1,
            coverBitmap = coverBmp
        )
        assertEquals("αterlβus (2025 Remaster)", resultNotif.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Aoi", resultNotif.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertNotNull(resultNotif.getLargeIcon())
        assertTrue(resultNotif.extras.getBoolean(AudioRecognitionLiveNotificationManager.EXTRA_REQUEST_PROMOTED_ONGOING))
        assertEquals("识曲完成", resultNotif.extras.getCharSequence(AudioRecognitionLiveNotificationManager.EXTRA_SHORT_CRITICAL_TEXT).toString())
        assertNotNull(resultNotif.contentIntent)
    }

    @Test
    @Config(qualifiers = "w412dp-h1600dp")
    fun testSearchScreen_openRecognitionRequestNavigatesDirectlyAndShowsCachedMatch() {
        val topMatch = RecognizedSongMatch(
            song = PlayableMedia.Online(
                id = "26000001",
                title = "αterlβus (2025 Remaster)",
                artist = "Aoi",
                album = "αterlβus (2025 Remaster)"
            )
        )
        AudioRecognitionLiveNotificationManager.recordResult(
            matches = listOf(topMatch),
            statusSummary = "已通过环境音识别到 1 首匹配歌曲",
            source = AudioRecognitionSource.MICROPHONE
        )
        val openRequests = MutableStateFlow(1)

        composeTestRule.setContent {
            SearchScreen(
                playerState = playerEngine,
                playerController = playerEngine,
                ncmApi = ncmApi,
                playlistManager = playlistManager,
                searchHistoryManager = searchHistoryManager,
                initialQuery = "",
                openRecognitionRequests = openRequests,
                onBack = {},
                onSongActionClick = { _, _ -> }
            )
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("recognition_mode_microphone").assertIsDisplayed()
        composeTestRule.onNodeWithText("αterlβus (2025 Remaster)", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithText("Aoi", useUnmergedTree = true).assertExists()
    }

    @Test
    fun testParseAudioMatchResponse_handlesNullResultAndNullSongArraysSafely() {
        val nullResultResp = ncmApi.parseAudioMatchResponse(
            body = """{"code":200,"data":{"result":null}}""",
            httpStatus = 200
        )
        assertEquals(200, nullResultResp.apiCode)
        assertTrue(nullResultResp.matches.isEmpty())

        val nullDataResp = ncmApi.parseAudioMatchResponse(
            body = """{"code":200,"data":null}""",
            httpStatus = 200
        )
        assertEquals(200, nullDataResp.apiCode)
        assertTrue(nullDataResp.matches.isEmpty())

        val nullSongFieldsResp = ncmApi.parseAudioMatchResponse(
            body = """{"code":200,"data":{"result":[{"startTime":12000,"score":0.92,"song":{"id":123456,"name":"Apollo","ar":null,"artists":null,"al":{"id":1,"name":"Arcaea","picUrl":"http://example.com/a.jpg"},"alia":null,"tns":null}}]}}""",
            httpStatus = 200
        )
        assertEquals(200, nullSongFieldsResp.apiCode)
        assertEquals(1, nullSongFieldsResp.matches.size)
        assertEquals("Apollo", nullSongFieldsResp.matches.first().song.title)
        assertEquals("https://example.com/a.jpg", nullSongFieldsResp.matches.first().song.coverUrl)
    }
}
