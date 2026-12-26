package Akari.NCM.player.ui

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AppLogger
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
import Akari.NCM.player.core.loudness.LoudnessSource
import Akari.NCM.player.data.CoverImageHelper
import Akari.NCM.player.data.LyricResult
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.data.UserSessionManager
import Akari.NCM.player.ui.screen.PlayerScreen
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

private class EnhancementFakePlayer(
    track: PlayableMedia,
    lyrics: LyricResult = LyricResult(emptyList(), LyricSource.NONE),
    usbExclusiveMode: Boolean = false,
    usbDeviceName: String? = null,
    uacVersion: String? = "未连接",
    usbDetails: UsbDeviceDetails? = null,
    initialLoudness: LoudnessNormalizationState = LoudnessNormalizationState()
) : PlayerState, PlayerController {
    override val currentMedia = MutableStateFlow<PlayableMedia?>(track)
    override val isPlaying = MutableStateFlow(false)
    override val playbackState = MutableStateFlow(PlaybackState.READY)
    override val currentPositionMs = MutableStateFlow(5_000L)
    override val durationMs = MutableStateFlow(180_000L)
    override val volume = MutableStateFlow(1f)
    override val repeatMode = MutableStateFlow(RepeatMode.OFF)
    override val shuffleEnabled = MutableStateFlow(false)
    override val playlist = MutableStateFlow(listOf(track))
    override val currentIndex = MutableStateFlow(0)
    override val error = MutableStateFlow<String?>(null)
    override val audioFormatInfo = MutableStateFlow(AudioFormatInfo())
    override val isUsbExclusiveMode = MutableStateFlow(usbExclusiveMode)
    override val connectedUsbDeviceName = MutableStateFlow(usbDeviceName)
    override val usbUacVersion = MutableStateFlow(uacVersion)
    override val usbDeviceDetails = MutableStateFlow(usbDetails)
    override val loudnessState = MutableStateFlow(initialLoudness)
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
    override fun setUsbExclusiveMode(enabled: Boolean) {
        isUsbExclusiveMode.value = enabled
    }
    override fun requestUsbPermission() {}
    override fun insertAsNext(media: PlayableMedia) {}
    override fun clearUrlCache() {}
    override fun release() {}
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerUiEnhancementsTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var sessionManager: UserSessionManager
    private lateinit var ncmApi: NcmApi

    private val sampleOnlineTrack = PlayableMedia.Online(
        id = "2001",
        title = "Odd Dice",
        artist = "millsage",
        album = "Odd Dice",
        coverUrl = "https://p1.music.126.net/test/cover.jpg?param=500y500",
        durationMs = 210_000L
    )

    private val sampleLyrics = LyricResult(
        lines = listOf(
            LyricLine(timeMs = 0L, text = "あ、比べる", translation = "啊 比一比"),
            LyricLine(timeMs = 4_000L, text = "瞬きもせず見比べる", translation = "连眼都不眨 一味比较"),
            LyricLine(timeMs = 9_000L, text = "似た雨が降る", translation = "下起相似的雨")
        ),
        source = LyricSource.ONLINE
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("ame_theme_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("app_logger_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "custom_playlists.json").delete()

        AppLogger.init(context)
        ThemePrefs.init(context)
        sessionManager = UserSessionManager(context)
        ncmApi = NcmApi(sessionManager)
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun testLyricSelectionMode_collapsesControlsAndBottomToolbar_andRestoresOnExit() {
        val fakePlayer = EnhancementFakePlayer(
            track = sampleOnlineTrack,
            lyrics = sampleLyrics
        )

        composeTestRule.setContent {
            PlayerScreen(
                playerState = fakePlayer,
                playerController = fakePlayer,
                ncmApi = ncmApi,
                onBackClick = {},
                onAddToPlaylistClick = {},
                onToggleQueueClick = {}
            )
        }
        composeTestRule.waitForIdle()

        // Expand full lyrics first
        composeTestRule.onNodeWithTag("collapsed_lyric_expand_trigger").performClick()
        composeTestRule.mainClock.advanceTimeBy(600)
        composeTestRule.waitForIdle()

        // Controls & bottom toolbar are visible before entering lyric selection
        composeTestRule.onNodeWithContentDescription("播放/暂停").assertIsDisplayed()
        composeTestRule.onNodeWithTag("btn_play_mode").assertIsDisplayed()
        composeTestRule.onNodeWithTag("btn_open_queue").assertIsDisplayed()
        composeTestRule.onNodeWithTag("btn_quick_functions").assertIsDisplayed()

        // Long-press a lyric line to enter lyric selection mode
        composeTestRule.onNodeWithTag("expanded_lyric_line_0", useUnmergedTree = true).performTouchInput {
            longClick()
        }
        composeTestRule.mainClock.advanceTimeBy(500)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("lyric_copy_action_bar", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(
            "Play/Pause control should collapse during lyric selection",
            0,
            composeTestRule.onAllNodesWithContentDescription("播放/暂停").fetchSemanticsNodes().size
        )
        assertEquals(
            "Previous control should collapse during lyric selection",
            0,
            composeTestRule.onAllNodesWithContentDescription("上一首").fetchSemanticsNodes().size
        )
        assertEquals(
            "Next control should collapse during lyric selection",
            0,
            composeTestRule.onAllNodesWithContentDescription("下一首").fetchSemanticsNodes().size
        )
        assertEquals(
            "Bottom toolbar buttons should collapse during lyric selection",
            0,
            composeTestRule.onAllNodesWithTag("btn_quick_functions").fetchSemanticsNodes().size
        )

        // Exit lyric selection mode -> controls & bottom toolbar restore upward
        composeTestRule.onNodeWithTag("btn_exit_lyric_copy_mode").performClick()
        composeTestRule.mainClock.advanceTimeBy(500)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithContentDescription("上一首").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("播放/暂停").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("下一首").assertIsDisplayed()
        composeTestRule.onNodeWithTag("btn_play_mode").assertIsDisplayed()
        composeTestRule.onNodeWithTag("btn_open_queue").assertIsDisplayed()
        composeTestRule.onNodeWithTag("btn_quick_functions").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun testUsbExclusiveActive_quickFunctionsShowsLoudnessOffset_andAttenuationStartsCollapsed() {
        ThemePrefs.usbPreAttenuationEnabled = true
        ThemePrefs.usbDefaultAttenuationDb = -12.0f

        val fakePlayer = EnhancementFakePlayer(
            track = sampleOnlineTrack,
            usbExclusiveMode = true,
            usbDeviceName = "MOONDROP Dawn Pro",
            uacVersion = "UAC 2.0",
            usbDetails = UsbDeviceDetails(
                deviceName = "/dev/bus/usb/001/002",
                productName = "MOONDROP Dawn Pro",
                vendorId = 0x1234,
                productId = 0x5678,
                uacVersion = "UAC 2.0",
                isExclusiveClaimed = true,
                hasPermission = true
            ),
            initialLoudness = LoudnessNormalizationState(
                isEnabled = true,
                sourceLoudnessLufs = -7.3f,
                appliedGainDb = -6.7f,
                source = LoudnessSource.NETEASE_ONLINE,
                isBypassedForUsbExclusive = true
            )
        )

        composeTestRule.setContent {
            PlayerScreen(
                playerState = fakePlayer,
                playerController = fakePlayer,
                ncmApi = ncmApi,
                onBackClick = {},
                onAddToPlaylistClick = {},
                onToggleQueueClick = {}
            )
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("btn_quick_functions").performClick()
        composeTestRule.mainClock.advanceTimeBy(600)
        composeTestRule.waitForIdle()

        // 1. Loudness card shows both USB bypass notice AND loudness gain offset value
        composeTestRule.onNodeWithText("USB 独占源码旁路 (Bit-Perfect)", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("-7.3 LUFS -> 增益: -6.7 dB", useUnmergedTree = true).assertIsDisplayed()

        // 2. Open USB Exclusive menu -> independent volume attenuation starts collapsed even when enabled
        composeTestRule.onNodeWithTag("quick_card_usb_exclusive").performClick()
        composeTestRule.mainClock.advanceTimeBy(400)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("quick_usb_pre_attenuation_header", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        assertEquals(
            "USB independent volume attenuation must be collapsed by default on opening USB options",
            0,
            composeTestRule.onAllNodesWithTag("slider_usb_pre_attenuation", useUnmergedTree = true).fetchSemanticsNodes().size
        )

        // Manual tap expands attenuation controls
        composeTestRule.onNodeWithTag("quick_usb_pre_attenuation_header", useUnmergedTree = true).performClick()
        composeTestRule.mainClock.advanceTimeBy(400)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("slider_usb_pre_attenuation", useUnmergedTree = true).performScrollTo().assertIsDisplayed()

        // Closing and reopening USB options resets attenuation back to collapsed
        composeTestRule.onNodeWithTag("quick_card_usb_exclusive").performScrollTo().performClick()
        composeTestRule.mainClock.advanceTimeBy(350)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quick_card_usb_exclusive").performScrollTo().performClick()
        composeTestRule.mainClock.advanceTimeBy(400)
        composeTestRule.waitForIdle()
        assertEquals(
            "USB independent volume attenuation should default to collapsed again on reopen",
            0,
            composeTestRule.onAllNodesWithTag("slider_usb_pre_attenuation", useUnmergedTree = true).fetchSemanticsNodes().size
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h640dp")
    fun testQuickFunctions_topTrackCardAndTitleScrollWithMenu() {
        val fakePlayer = EnhancementFakePlayer(track = sampleOnlineTrack)

        composeTestRule.setContent {
            PlayerScreen(
                playerState = fakePlayer,
                playerController = fakePlayer,
                ncmApi = ncmApi,
                onBackClick = {},
                onAddToPlaylistClick = {},
                onToggleQueueClick = {}
            )
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("btn_quick_functions").performClick()
        composeTestRule.mainClock.advanceTimeBy(600)
        composeTestRule.waitForIdle()

        // Expand Playback Status so the scrollable menu clearly overflows the 640dp screen height
        composeTestRule.onNodeWithTag("quick_card_playback_status").performClick()
        composeTestRule.mainClock.advanceTimeBy(400)
        composeTestRule.waitForIdle()

        val initialTrackTop = composeTestRule.onNodeWithTag("quick_functions_track_header", useUnmergedTree = true)
            .getBoundsInRoot().top
        val initialTitleTop = composeTestRule.onNodeWithTag("quick_functions_title_row", useUnmergedTree = true)
            .getBoundsInRoot().top

        // Scroll menu upward
        composeTestRule.onNodeWithTag("quick_functions_scroll_container", useUnmergedTree = true).performTouchInput {
            swipeUp(startY = bottom * 0.8f, endY = top + 40f, durationMillis = 250)
        }
        composeTestRule.mainClock.advanceTimeBy(400)
        composeTestRule.waitForIdle()

        val scrolledTrackTop = composeTestRule.onNodeWithTag("quick_functions_track_header", useUnmergedTree = true)
            .getBoundsInRoot().top
        val scrolledTitleTop = composeTestRule.onNodeWithTag("quick_functions_title_row", useUnmergedTree = true)
            .getBoundsInRoot().top

        assertTrue(
            "Top song card should scroll upward with menu (initial=$initialTrackTop, after=$scrolledTrackTop)",
            scrolledTrackTop < initialTrackTop
        )
        assertTrue(
            "'快捷功能与外观' title should scroll upward with menu (initial=$initialTitleTop, after=$scrolledTitleTop)",
            scrolledTitleTop < initialTitleTop
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun testLongPressAlbumCover_opensFullscreenCoverWithSaveButton_andNotWhenLyricsExpanded() {
        val fakePlayer = EnhancementFakePlayer(
            track = sampleOnlineTrack,
            lyrics = sampleLyrics
        )

        composeTestRule.setContent {
            PlayerScreen(
                playerState = fakePlayer,
                playerController = fakePlayer,
                ncmApi = ncmApi,
                onBackClick = {},
                onAddToPlaylistClick = {},
                onToggleQueueClick = {}
            )
        }
        composeTestRule.waitForIdle()

        // Long-press large album cover when queue & lyrics are not expanded
        composeTestRule.onNodeWithTag("player_album_cover").performTouchInput {
            longClick()
        }
        composeTestRule.mainClock.advanceTimeBy(400)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("fullscreen_cover_overlay", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("fullscreen_cover_image", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("btn_save_fullscreen_cover", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("保存封面", useUnmergedTree = true).assertIsDisplayed()

        // Close fullscreen cover preview
        composeTestRule.onNodeWithTag("btn_close_fullscreen_cover", useUnmergedTree = true).performClick()
        composeTestRule.mainClock.advanceTimeBy(400)
        composeTestRule.waitForIdle()

        assertEquals(
            0,
            composeTestRule.onAllNodesWithTag("fullscreen_cover_overlay", useUnmergedTree = true).fetchSemanticsNodes().size
        )

        // Expand lyrics -> mini cover long-press must NOT open fullscreen cover
        composeTestRule.onNodeWithTag("collapsed_lyric_expand_trigger").performClick()
        composeTestRule.mainClock.advanceTimeBy(600)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("player_album_cover").performTouchInput {
            longClick()
        }
        composeTestRule.mainClock.advanceTimeBy(400)
        composeTestRule.waitForIdle()

        assertEquals(
            0,
            composeTestRule.onAllNodesWithTag("fullscreen_cover_overlay", useUnmergedTree = true).fetchSemanticsNodes().size
        )
    }

    @Test
    fun testCoverImageHelper_resolvesMaxResolutionUrlAndFileNameAndFormat() {
        assertEquals(
            "https://p1.music.126.net/abc/123.jpg",
            CoverImageHelper.resolveMaxResolutionCoverUrl("http://p1.music.126.net/abc/123.jpg?param=500y500")
        )
        assertEquals(
            "https://p2.music.126.net/abc/123.jpg?keep=1",
            CoverImageHelper.resolveMaxResolutionCoverUrl("https://p2.music.126.net/abc/123.jpg?keep=1&param=512y512")
        )
        assertEquals(
            "https://p3.music.126.net/abc/123.jpg",
            CoverImageHelper.resolveMaxResolutionCoverUrl("https://p3.music.126.net/abc/123.jpg?imageView&thumbnail=500y500&quality=75")
        )
        assertEquals(
            "file:///cache/covers/embedded_v2_123.jpg",
            CoverImageHelper.resolveMaxResolutionCoverUrl("file:///cache/covers/embedded_v2_123.jpg")
        )

        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        assertEquals("image/png" to "png", CoverImageHelper.detectImageFormat(pngHeader))

        val jpegHeader = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        assertEquals("image/jpeg" to "jpg", CoverImageHelper.detectImageFormat(jpegHeader))

        assertEquals(
            "Odd_Dice - millsage.jpg",
            CoverImageHelper.buildCoverFileName("Odd/Dice", "millsage", "jpg")
        )
    }
}
