package Akari.NCM.player.ui

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AudioFormat
import Akari.NCM.player.core.AudioFormatInfo
import Akari.NCM.player.core.LyricLine
import Akari.NCM.player.core.LyricSource
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaybackState
import Akari.NCM.player.core.PlayerController
import Akari.NCM.player.core.PlayerState
import Akari.NCM.player.core.PlaylistSourceType
import Akari.NCM.player.core.RepeatMode
import Akari.NCM.player.core.UsbDeviceDetails
import Akari.NCM.player.core.loudness.LoudnessNormalizationState
import Akari.NCM.player.data.LyricResult
import Akari.NCM.player.data.PlaylistManager
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.data.UsbAudioManager
import Akari.NCM.player.data.UserSessionManager
import Akari.NCM.player.player.AmePlayerEngine
import Akari.NCM.player.ui.screen.HomepageCache
import Akari.NCM.player.ui.screen.MainScreen
import Akari.NCM.player.ui.screen.PlayerScreen
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
class PlaylistManageAndLyricTogglePrefsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var sessionManager: UserSessionManager
    private lateinit var playlistManager: PlaylistManager
    private lateinit var ncmApi: NcmApi
    private lateinit var usbAudioManager: UsbAudioManager
    private var playerEngine: AmePlayerEngine? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("ame_theme_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "custom_playlists.json").delete()
        ThemePrefs.init(context)

        sessionManager = UserSessionManager(context)
        sessionManager.clearSession()
        ncmApi = NcmApi(sessionManager)
        playlistManager = PlaylistManager(context)
        usbAudioManager = UsbAudioManager(context)
        HomepageCache.clear()
    }

    @After
    fun tearDown() {
        playerEngine?.release()
        playerEngine = null
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun playlistDeleteButtonOnlyVisibleInManageMode_withConfirmDialog_andNoAutoSelectFirst() {
        val engine = AmePlayerEngine(context, ncmApi, usbAudioManager, sessionManager)
        playerEngine = engine
        val p1 = playlistManager.createPlaylist("歌单甲")
        val p2 = playlistManager.createPlaylist("歌单乙")

        composeTestRule.setContent {
            MainScreen(playerEngine = engine)
        }
        composeTestRule.waitForIdle()

        // Switch to "我的" tab
        composeTestRule.onNodeWithContentDescription("我的").performClick()
        composeTestRule.waitForIdle()

        // Normal mode: playlists shown, delete buttons hidden
        composeTestRule.onNodeWithText("歌单甲").assertIsDisplayed()
        composeTestRule.onNodeWithText("歌单乙").assertIsDisplayed()
        assertEquals(
            "Delete buttons must not be displayed outside playlist management mode",
            0,
            composeTestRule.onAllNodesWithContentDescription("删除歌单").fetchSemanticsNodes().size
        )
        composeTestRule.onNodeWithTag("btn_delete_playlist_${p1.id}").assertDoesNotExist()
        composeTestRule.onNodeWithTag("btn_delete_playlist_${p2.id}").assertDoesNotExist()

        // Enter playlist management mode -> 0 playlists selected (first playlist NOT auto-checked)
        composeTestRule.onNodeWithTag("btn_my_manage_playlists").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("playlist_multi_select_bar").assertIsDisplayed()
        composeTestRule.onNodeWithText("已选 0 个歌单").assertIsDisplayed()
        composeTestRule.onNodeWithTag("checkbox_select_playlist_${p1.id}").assertIsOff()
        composeTestRule.onNodeWithTag("checkbox_select_playlist_${p2.id}").assertIsOff()
        composeTestRule.onNodeWithTag("btn_batch_delete_playlists").assertIsNotEnabled()

        // Delete buttons are now visible in management mode
        composeTestRule.onNodeWithTag("btn_delete_playlist_${p1.id}").assertIsDisplayed()
        composeTestRule.onNodeWithTag("btn_delete_playlist_${p2.id}").assertIsDisplayed()

        // Click single delete button -> secondary confirmation dialog appears; canceling keeps playlist
        composeTestRule.onNodeWithTag("btn_delete_playlist_${p1.id}").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("确定要删除歌单「歌单甲」吗？（仅移除本地列表中的歌单，不会删除云端账号数据）").assertIsDisplayed()
        composeTestRule.onNodeWithText("取消").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("歌单甲").assertIsDisplayed()

        // Confirm single delete -> playlist removed, remains in management mode for remaining playlist
        composeTestRule.onNodeWithTag("btn_delete_playlist_${p1.id}").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("确认删除").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("歌单甲").assertDoesNotExist()
        composeTestRule.onNodeWithText("歌单乙").assertIsDisplayed()
        composeTestRule.onNodeWithTag("playlist_multi_select_bar").assertIsDisplayed()

        // Select remaining playlist -> batch delete becomes enabled and confirms deletion
        composeTestRule.onNodeWithTag("checkbox_select_playlist_${p2.id}").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("已选 1 个歌单").assertIsDisplayed()
        composeTestRule.onNodeWithTag("checkbox_select_playlist_${p2.id}").assertIsOn()
        composeTestRule.onNodeWithTag("btn_batch_delete_playlists").assertIsEnabled()

        composeTestRule.onNodeWithTag("btn_batch_delete_playlists").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("确定要删除选中的 1 个歌单吗？（仅移除本地列表中的歌单，不会删除云端账号数据）").assertIsDisplayed()
        composeTestRule.onNodeWithText("确认删除").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("歌单乙").assertDoesNotExist()
        composeTestRule.onNodeWithTag("playlist_multi_select_bar").assertDoesNotExist()
    }

    @Test
    fun themePrefs_lyricToggleDefaultsToTranslationOnly_andPersistsAcrossReload() {
        assertTrue("Translation should be enabled by default", ThemePrefs.lyricShowTranslation)
        assertFalse("Romaji should be disabled by default", ThemePrefs.lyricShowRomaji)
        assertTrue(ThemePrefs.lyricShowTranslationFlow.value)
        assertFalse(ThemePrefs.lyricShowRomajiFlow.value)

        ThemePrefs.lyricShowTranslation = false
        ThemePrefs.lyricShowRomaji = true

        assertFalse(ThemePrefs.lyricShowTranslationFlow.value)
        assertTrue(ThemePrefs.lyricShowRomajiFlow.value)

        // Simulate cold app restart by re-initializing ThemePrefs from SharedPreferences
        ThemePrefs.init(context)
        assertFalse("Disabled translation setting must persist across restart", ThemePrefs.lyricShowTranslation)
        assertTrue("Enabled romaji setting must persist across restart", ThemePrefs.lyricShowRomaji)
        assertFalse(ThemePrefs.lyricShowTranslationFlow.value)
        assertTrue(ThemePrefs.lyricShowRomajiFlow.value)
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun playerScreen_remembersLyricTranslationAndRomajiTogglesAcrossReentryAndRestart() {
        val sampleTrack = PlayableMedia.LocalNcm(
            id = "9001",
            title = "夜に駆ける",
            artist = "YOASOBI",
            album = "THE BOOK",
            uri = "file:///storage/emulated/0/Music/yoru.flac",
            format = AudioFormat.FLAC,
            isNcm = false
        )
        val sampleLyrics = LyricResult(
            lines = listOf(
                LyricLine(
                    timeMs = 0L,
                    text = "沈むように溶けてゆくように",
                    translation = "仿佛下沉般融化般",
                    romaji = "shizumu you ni tokete yuku you ni"
                )
            ),
            source = LyricSource.YRC
        )
        val fakePlayer = FakeLyricsPlayer(sampleTrack, sampleLyrics)
        var showPlayer by mutableStateOf(true)

        composeTestRule.setContent {
            if (showPlayer) {
                PlayerScreen(
                    playerState = fakePlayer,
                    playerController = fakePlayer,
                    ncmApi = ncmApi,
                    playlistManager = playlistManager,
                    sessionManager = sessionManager,
                    onBackClick = {},
                    onAddToPlaylistClick = {},
                    onToggleQueueClick = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Default state: only translation is enabled, romaji is disabled
        composeTestRule.onNodeWithText("仿佛下沉般融化般").assertIsDisplayed()
        composeTestRule.onNodeWithText("shizumu you ni tokete yuku you ni").assertDoesNotExist()

        // Open translation/romaji menu -> verify checkmarks match default (translation ON, romaji OFF)
        composeTestRule.onNodeWithContentDescription("翻译与注音开关").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("已开启翻译", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("已开启注音", useUnmergedTree = true).assertDoesNotExist()

        // Disable translation
        composeTestRule.onNodeWithTag("menu_toggle_lyric_translation").performClick()
        composeTestRule.waitForIdle()
        assertFalse(ThemePrefs.lyricShowTranslation)
        composeTestRule.onNodeWithText("仿佛下沉般融化般").assertDoesNotExist()

        // Enable romaji
        composeTestRule.onNodeWithContentDescription("翻译与注音开关").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("menu_toggle_lyric_romaji").performClick()
        composeTestRule.waitForIdle()
        assertTrue(ThemePrefs.lyricShowRomaji)
        composeTestRule.onNodeWithText("shizumu you ni tokete yuku you ni").assertIsDisplayed()

        // Leave PlayerScreen and re-enter -> previous settings must be preserved
        showPlayer = false
        composeTestRule.waitForIdle()
        // Also simulate app restart by reloading ThemePrefs from disk before re-entering
        ThemePrefs.init(context)
        showPlayer = true
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("仿佛下沉般融化般").assertDoesNotExist()
        composeTestRule.onNodeWithText("shizumu you ni tokete yuku you ni").assertIsDisplayed()

        composeTestRule.onNodeWithContentDescription("翻译与注音开关").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("已开启翻译", useUnmergedTree = true).assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("已开启注音", useUnmergedTree = true).assertIsDisplayed()
    }
}

private class FakeLyricsPlayer(
    track: PlayableMedia,
    lyrics: LyricResult
) : PlayerState, PlayerController {
    override val currentMedia = MutableStateFlow<PlayableMedia?>(track)
    override val isPlaying = MutableStateFlow(false)
    override val playbackState = MutableStateFlow(PlaybackState.READY)
    override val currentPositionMs = MutableStateFlow(500L)
    override val durationMs = MutableStateFlow(180_000L)
    override val volume = MutableStateFlow(1f)
    override val repeatMode = MutableStateFlow(RepeatMode.OFF)
    override val shuffleEnabled = MutableStateFlow(false)
    override val playlist = MutableStateFlow(listOf(track))
    override val shuffledOrderIndices = MutableStateFlow(listOf(0))
    override val currentIndex = MutableStateFlow(0)
    override val error = MutableStateFlow<String?>(null)
    override val audioFormatInfo = MutableStateFlow(AudioFormatInfo())
    override val isUsbExclusiveMode = MutableStateFlow(false)
    override val connectedUsbDeviceName = MutableStateFlow<String?>(null)
    override val usbUacVersion = MutableStateFlow<String?>("未连接")
    override val usbDeviceDetails = MutableStateFlow<UsbDeviceDetails?>(null)
    override val loudnessState = MutableStateFlow(LoudnessNormalizationState())
    override val currentLyricsResult = MutableStateFlow(lyrics)

    override fun load(media: PlayableMedia) {}
    override fun loadPlaylist(items: List<PlayableMedia>, startIndex: Int, sourceType: PlaylistSourceType) {}
    override fun play() {}
    override fun pause() {}
    override fun togglePlayPause() {}
    override fun seekTo(positionMs: Long) {}
    override fun skipToNext() {}
    override fun skipToPrevious() {}
    override fun skipToIndex(index: Int) {}
    override fun setRepeatMode(mode: RepeatMode) {}
    override fun toggleShuffle() {}
    override fun setVolume(volume: Float) {}
    override fun setUsbExclusiveMode(enabled: Boolean) {}
    override fun insertAsNext(media: PlayableMedia) {}
    override fun clearUrlCache() {}
    override fun release() {}
}
