package Akari.NCM.player.ui

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AudioFormat
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.data.CustomPlaylist
import Akari.NCM.player.data.PlayableMediaDTO
import Akari.NCM.player.data.PlaylistCategory
import Akari.NCM.player.data.PlaylistManager
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.data.UsbAudioManager
import Akari.NCM.player.data.UserSessionManager
import Akari.NCM.player.player.AmePlayerEngine
import Akari.NCM.player.ui.screen.HomepageCache
import Akari.NCM.player.ui.screen.MainScreen
import Akari.NCM.player.ui.screen.buildReorderableTrackEntries
import Akari.NCM.player.ui.screen.canReorderPlaylistTracks
import Akari.NCM.player.ui.screen.computeDragAutoScrollSpeed
import Akari.NCM.player.ui.screen.computeDraggedItemTranslationY
import Akari.NCM.player.ui.screen.moveListItem
import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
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
class PlaylistTrackMultiSelectReorderTest {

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

    private fun sampleDto(id: String, title: String) = PlayableMediaDTO(
        id = id,
        title = title,
        artist = "Artist $id",
        album = "Album $id",
        uri = "file:///storage/emulated/0/Music/$id.flac",
        format = "FLAC",
        isLocal = true
    )

    @Test
    fun buildReorderableTrackEntries_assignsStableUniqueKeysIncludingDuplicates() {
        val s1 = sampleDto("101", "Track A")
        val s2 = sampleDto("102", "Track B")
        val s1Dup = sampleDto("101", "Track A")

        val entries = buildReorderableTrackEntries(listOf(s1, s2, s1Dup))
        assertEquals(3, entries.size)
        assertEquals(3, entries.map { it.stableKey }.toSet().size)
        assertEquals("101_file:///storage/emulated/0/Music/101.flac#0", entries[0].stableKey)
        assertEquals("102_file:///storage/emulated/0/Music/102.flac#0", entries[1].stableKey)
        assertEquals("101_file:///storage/emulated/0/Music/101.flac#1", entries[2].stableKey)
    }

    @Test
    fun moveListItem_movesCorrectlyAndGuardsBounds() {
        val list = listOf("A", "B", "C", "D")
        assertEquals(listOf("B", "C", "A", "D"), moveListItem(list, 0, 2))
        assertEquals(listOf("A", "D", "B", "C"), moveListItem(list, 3, 1))
        assertEquals(list, moveListItem(list, -1, 2))
        assertEquals(list, moveListItem(list, 0, 10))
        assertEquals(list, moveListItem(list, 1, 1))
    }

    @Test
    fun computeDragAutoScrollSpeed_triggersNearEdgesAndRespectsBottomContentPadding() {
        // Viewport: -24..2376, top padding = 24, bottom padding (MiniPlayerBar) = 312
        // Safe content area: 0..2064, edgeThreshold = 264 -> topTrigger = 264, bottomTrigger = 1800
        val middleSpeed = computeDragAutoScrollSpeed(
            itemTop = 800f,
            itemBottom = 980f,
            viewportStart = -24,
            viewportEnd = 2376,
            beforeContentPadding = 24,
            afterContentPadding = 312,
            edgeThresholdPx = 264f,
            minSpeedPxPerSec = 260f,
            maxSpeedPxPerSec = 900f
        )
        assertEquals(0f, middleSpeed, 0.01f)

        // Approaching bottom above MiniPlayerBar -> positive downward scroll speed
        val nearBottomSpeed = computeDragAutoScrollSpeed(
            itemTop = 1700f,
            itemBottom = 1880f,
            viewportStart = -24,
            viewportEnd = 2376,
            beforeContentPadding = 24,
            afterContentPadding = 312,
            edgeThresholdPx = 264f,
            minSpeedPxPerSec = 260f,
            maxSpeedPxPerSec = 900f
        )
        assertTrue("Expected positive downward speed near bottom edge, got $nearBottomSpeed", nearBottomSpeed > 260f)

        // Deeper toward bottom edge -> faster downward scroll speed
        val deeperBottomSpeed = computeDragAutoScrollSpeed(
            itemTop = 1900f,
            itemBottom = 2080f,
            viewportStart = -24,
            viewportEnd = 2376,
            beforeContentPadding = 24,
            afterContentPadding = 312,
            edgeThresholdPx = 264f,
            minSpeedPxPerSec = 260f,
            maxSpeedPxPerSec = 900f
        )
        assertTrue(
            "Expected faster scroll speed when closer to bottom ($deeperBottomSpeed > $nearBottomSpeed)",
            deeperBottomSpeed > nearBottomSpeed
        )

        // Approaching top edge -> negative upward scroll speed
        val nearTopSpeed = computeDragAutoScrollSpeed(
            itemTop = 100f,
            itemBottom = 280f,
            viewportStart = -24,
            viewportEnd = 2376,
            beforeContentPadding = 24,
            afterContentPadding = 312,
            edgeThresholdPx = 264f,
            minSpeedPxPerSec = 260f,
            maxSpeedPxPerSec = 900f
        )
        assertTrue("Expected negative upward speed near top edge, got $nearTopSpeed", nearTopSpeed < -260f)

        // Degenerate tiny viewport -> safely returns 0f
        val tinyViewportSpeed = computeDragAutoScrollSpeed(
            itemTop = 0f,
            itemBottom = 100f,
            viewportStart = 0,
            viewportEnd = 400,
            beforeContentPadding = 50,
            afterContentPadding = 100,
            edgeThresholdPx = 200f,
            minSpeedPxPerSec = 260f,
            maxSpeedPxPerSec = 900f
        )
        assertEquals(0f, tinyViewportSpeed, 0.01f)
    }

    @Test
    fun computeDraggedItemTranslationY_tracksFingerWithoutDriftAcrossSwapsAndScrolls() {
        // Item starts at offset 200; finger grabs 60px below item top (pointerY = 260)
        assertEquals(0f, computeDraggedItemTranslationY(pointerYInList = 260f, grabOffsetInItem = 60f, currentItemOffset = 200), 0.01f)

        // Finger moves down 250px -> pointerY = 510; item swaps down to offset 380
        // Visual top must stay 380 + translationY == 450 (200 + 250)
        val afterSwap = computeDraggedItemTranslationY(pointerYInList = 510f, grabOffsetInItem = 60f, currentItemOffset = 380)
        assertEquals(70f, afterSwap, 0.01f)
        assertEquals(450f, 380f + afterSwap, 0.01f)

        // LazyColumn auto-scrolls down 50px -> item offset shifts to 330 while finger stays at 510
        // Visual top must STILL be 450 with zero drift
        val afterScroll = computeDraggedItemTranslationY(pointerYInList = 510f, grabOffsetInItem = 60f, currentItemOffset = 330)
        assertEquals(120f, afterScroll, 0.01f)
        assertEquals(450f, 330f + afterScroll, 0.01f)
    }

    @Test
    fun canReorderPlaylistTracks_respectsOwnershipAndFilterState() {
        val twoSongs = listOf(sampleDto("1", "One"), sampleDto("2", "Two"))
        val oneSong = listOf(sampleDto("1", "One"))

        val localCustom = CustomPlaylist(
            id = "local_1",
            name = "本地歌单",
            songs = twoSongs,
            category = PlaylistCategory.AME
        )
        assertTrue(canReorderPlaylistTracks(localCustom, hasApi = false, isLoggedIn = false, "", false, 0))
        assertFalse(canReorderPlaylistTracks(localCustom, hasApi = false, isLoggedIn = false, "One", false, 0))
        assertFalse(canReorderPlaylistTracks(localCustom, hasApi = false, isLoggedIn = false, "", true, 1))
        assertFalse(canReorderPlaylistTracks(localCustom.copy(songs = oneSong), hasApi = false, isLoggedIn = false, "", false, 0))

        val createdCloud = CustomPlaylist(
            id = "cloud_1",
            name = "云端自建",
            songs = twoSongs,
            ncmPlaylistId = 123456L,
            category = PlaylistCategory.CREATED
        )
        assertTrue(canReorderPlaylistTracks(createdCloud, hasApi = true, isLoggedIn = true, "", false, 0))
        assertFalse(canReorderPlaylistTracks(createdCloud, hasApi = true, isLoggedIn = false, "", false, 0))

        val subscribedCloud = createdCloud.copy(category = PlaylistCategory.SUBSCRIBED_PLAYLIST)
        assertFalse(canReorderPlaylistTracks(subscribedCloud, hasApi = true, isLoggedIn = true, "", false, 0))

        val cloudAlbum = createdCloud.copy(ncmAlbumId = 999L, category = PlaylistCategory.SUBSCRIBED_ALBUM)
        assertFalse(canReorderPlaylistTracks(cloudAlbum, hasApi = true, isLoggedIn = true, "", false, 0))

        val systemLocal = localCustom.copy(ncmPlaylistId = PlaylistManager.DOWNLOADED_PLAYLIST_ID)
        assertFalse(canReorderPlaylistTracks(systemLocal, hasApi = true, isLoggedIn = true, "", false, 0))
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun playlistDetail_multiSelectModeAllowsLongPressDragReorderAndPreservesSelection() {
        val engine = AmePlayerEngine(context, ncmApi, usbAudioManager, sessionManager)
        playerEngine = engine

        val playlist = playlistManager.createPlaylist("排序测试歌单")
        val track1 = PlayableMedia.LocalNcm(
            id = "1001",
            title = "第一首歌",
            artist = "歌手甲",
            album = "专辑甲",
            uri = "file:///storage/emulated/0/Music/t1.flac",
            format = AudioFormat.FLAC,
            isNcm = false
        )
        val track2 = PlayableMedia.LocalNcm(
            id = "1002",
            title = "第二首歌",
            artist = "歌手乙",
            album = "专辑乙",
            uri = "file:///storage/emulated/0/Music/t2.flac",
            format = AudioFormat.FLAC,
            isNcm = false
        )
        val track3 = PlayableMedia.LocalNcm(
            id = "1003",
            title = "第三首歌",
            artist = "歌手丙",
            album = "专辑丙",
            uri = "file:///storage/emulated/0/Music/t3.flac",
            format = AudioFormat.FLAC,
            isNcm = false
        )
        playlistManager.addSongsToPlaylist(playlist.id, listOf(track1, track2, track3))

        composeTestRule.setContent {
            MainScreen(playerEngine = engine)
        }
        composeTestRule.waitForIdle()

        // Open "我的" tab and enter the playlist detail screen
        composeTestRule.onNodeWithContentDescription("我的").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("排序测试歌单").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("第一首歌").assertIsDisplayed()
        composeTestRule.onNodeWithTag("song_drag_handle_1001", useUnmergedTree = true).assertDoesNotExist()

        val initialTop1 = composeTestRule.onNodeWithTag("playlist_track_item_1001").getUnclippedBoundsInRoot().top
        val initialTop2 = composeTestRule.onNodeWithTag("playlist_track_item_1002").getUnclippedBoundsInRoot().top
        assertTrue("Expected track 1001 to start above track 1002", initialTop1 < initialTop2)

        // Step 1: Long-press the first song to enter multi-select mode
        composeTestRule.onNodeWithTag("playlist_track_item_1001").performTouchInput {
            longClick()
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("track_multi_select_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("song_select_checkbox_1001").assertIsOn()
        composeTestRule.onNodeWithTag("song_drag_handle_1001", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("song_drag_handle_1002", useUnmergedTree = true).assertIsDisplayed()

        // Step 2: While in multi-select mode, long-press and drag the first song downward to reorder
        composeTestRule.onNodeWithTag("playlist_track_item_1001").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 120L)
            move()
            advanceEventTime(32L)
            repeat(8) {
                moveBy(Offset(0f, 36f))
                advanceEventTime(32L)
            }
            up()
        }
        composeTestRule.waitForIdle()

        val afterTop1 = composeTestRule.onNodeWithTag("playlist_track_item_1001").getUnclippedBoundsInRoot().top
        val afterTop2 = composeTestRule.onNodeWithTag("playlist_track_item_1002").getUnclippedBoundsInRoot().top
        assertTrue(
            "Expected track 1001 ($afterTop1) to move below track 1002 ($afterTop2) after long-press drag",
            afterTop1 > afterTop2
        )

        // Multi-select mode and selection on track 1001 should remain intact after dragging
        composeTestRule.onNodeWithTag("track_multi_select_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("song_select_checkbox_1001").assertIsOn()

        // Exit multi-select mode -> drag handles hide
        composeTestRule.onNodeWithTag("btn_exit_track_multi_select").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("track_multi_select_bar").assertDoesNotExist()
        composeTestRule.onNodeWithTag("song_drag_handle_1001", useUnmergedTree = true).assertDoesNotExist()
    }
}
