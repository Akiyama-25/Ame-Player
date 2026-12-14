package Akari.NCM.player.ui

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.AudioFormat
import Akari.NCM.player.core.AudioFormatInfo
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaybackState
import Akari.NCM.player.core.PlayerController
import Akari.NCM.player.core.PlayerState
import Akari.NCM.player.core.PlaylistSourceType
import Akari.NCM.player.core.RepeatMode
import Akari.NCM.player.core.UsbDeviceDetails
import Akari.NCM.player.core.loudness.LoudnessNormalizationState
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.data.UsbAudioManager
import Akari.NCM.player.data.UserSessionManager
import Akari.NCM.player.player.AmePlayerEngine
import Akari.NCM.player.ui.component.CoverPaletteCache
import Akari.NCM.player.ui.component.ExtractedCoverColors
import Akari.NCM.player.ui.component.buildDisplayedQueueEntries
import Akari.NCM.player.ui.component.rememberPlayerCoverPalette
import Akari.NCM.player.ui.component.resolveScreenTopCornerRadiusPx
import Akari.NCM.player.ui.component.shouldShowDrawerTopCorners
import Akari.NCM.player.ui.screen.MainScreen
import Akari.NCM.player.ui.screen.PlayerScreen
import Akari.NCM.player.ui.theme.LocalSystemBarAppearanceController
import Akari.NCM.player.ui.theme.SystemBarAppearanceController
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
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

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerQueuePullDownTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var sessionManager: UserSessionManager
    private lateinit var ncmApi: NcmApi
    private lateinit var usbAudioManager: UsbAudioManager
    private lateinit var playerEngine: AmePlayerEngine

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("ame_theme_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        AppLogger.init(context)
        ThemePrefs.init(context)

        sessionManager = UserSessionManager(context)
        ncmApi = NcmApi(sessionManager)
        usbAudioManager = UsbAudioManager(context)
        playerEngine = AmePlayerEngine(context, ncmApi, usbAudioManager, sessionManager)
    }

    @After
    fun tearDown() {
        playerEngine.release()
    }

    @Test
    fun testExoPlayerDoesNotPauseAtEndOfMediaItems() {
        assertFalse(
            "pauseAtEndOfMediaItems must be false so ExoPlayer advances naturally to next track",
            playerEngine.player.pauseAtEndOfMediaItems
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h1200dp")
    fun testPortraitPlayQueue_pullDownFromTopDismissesQueue() {
        val sampleTracks = listOf(
            PlayableMedia.LocalNcm(
                id = "101",
                title = "Track One",
                artist = "Artist A",
                album = "Album A",
                uri = "file:///storage/emulated/0/Music/one.flac",
                format = AudioFormat.FLAC,
                isNcm = false
            ),
            PlayableMedia.LocalNcm(
                id = "102",
                title = "Track Two",
                artist = "Artist B",
                album = "Album B",
                uri = "file:///storage/emulated/0/Music/two.flac",
                format = AudioFormat.FLAC,
                isNcm = false
            )
        )
        composeTestRule.runOnUiThread {
            playerEngine.loadPlaylist(sampleTracks, startIndex = 0)
        }

        composeTestRule.setContent {
            PlayerScreen(
                playerState = playerEngine,
                playerController = playerEngine,
                ncmApi = ncmApi,
                onBackClick = {},
                onAddToPlaylistClick = {},
                onToggleQueueClick = {}
            )
        }
        composeTestRule.waitForIdle()

        // Open playlist queue sheet
        composeTestRule.onNodeWithTag("btn_open_queue").performClick()
        composeTestRule.mainClock.advanceTimeBy(600)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("play_queue_sheet", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("play_queue_pull_handle").assertIsDisplayed()

        // Short slow pull down does not dismiss; queue springs back
        composeTestRule.onNodeWithTag("play_queue_pull_handle").performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 35f, durationMillis = 300)
        }
        composeTestRule.mainClock.advanceTimeBy(600)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("play_queue_sheet", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("play_queue_pull_handle").assertIsDisplayed()

        // Full pull down from top handle dismisses the play queue
        composeTestRule.onNodeWithTag("play_queue_pull_handle").performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 420f, durationMillis = 180)
        }
        composeTestRule.mainClock.advanceTimeBy(600)
        composeTestRule.waitForIdle()

        assertEquals(
            "Play queue should be dismissed after pulling down from the top handle",
            0,
            composeTestRule.onAllNodesWithTag("play_queue_sheet", useUnmergedTree = true).fetchSemanticsNodes().size
        )
        assertEquals(
            "Play queue pull handle should be removed after dismissal",
            0,
            composeTestRule.onAllNodesWithTag("play_queue_pull_handle").fetchSemanticsNodes().size
        )
    }

    @Test
    fun testAmePlayerEngine_shuffledOrderIndices_matchesExoPlayerTimeline() {
        val tracks = (1..5).map { idx ->
            PlayableMedia.LocalNcm(
                id = "track_$idx",
                title = "Track $idx",
                artist = "Artist $idx",
                album = "Album $idx",
                uri = "file:///storage/emulated/0/Music/track_$idx.flac",
                format = AudioFormat.FLAC,
                isNcm = false
            )
        }
        composeTestRule.runOnUiThread {
            playerEngine.loadPlaylist(tracks, startIndex = 0)
            if (!playerEngine.shuffleEnabled.value) {
                playerEngine.toggleShuffle()
            }
        }
        composeTestRule.waitForIdle()

        val exposedOrder = playerEngine.shuffledOrderIndices.value
        assertEquals(tracks.size, exposedOrder.size)
        assertEquals((0 until tracks.size).toSet(), exposedOrder.toSet())
        val timelineOrder = AmePlayerEngine.computeShuffledOrderIndices(playerEngine.player.currentTimeline)
        assertEquals(timelineOrder, exposedOrder)

        val actualEntries = buildDisplayedQueueEntries(
            playlist = tracks,
            shuffleEnabled = true,
            isInfiniteMode = false,
            useActualShuffleOrder = true,
            shuffledOrderIndices = exposedOrder
        )
        assertEquals(exposedOrder, actualEntries.map { it.originalIndex })

        val originalEntries = buildDisplayedQueueEntries(
            playlist = tracks,
            shuffleEnabled = true,
            isInfiniteMode = false,
            useActualShuffleOrder = false,
            shuffledOrderIndices = exposedOrder
        )
        assertEquals((0 until tracks.size).toList(), originalEntries.map { it.originalIndex })
    }

    @Test
    fun testAmePlayerEngine_loadPlaylistAndReshuffle_startsWithSelectedTrack() {
        val tracks = (0 until 8).map { idx ->
            PlayableMedia.LocalNcm(
                id = "shuffle_track_$idx",
                title = "Track $idx",
                artist = "Artist $idx",
                album = "Album $idx",
                uri = "file:///storage/emulated/0/Music/shuffle_$idx.flac",
                format = AudioFormat.FLAC,
                isNcm = false
            )
        }
        composeTestRule.runOnUiThread {
            if (!playerEngine.shuffleEnabled.value) {
                playerEngine.toggleShuffle()
            }
            playerEngine.loadPlaylist(tracks, startIndex = 4)
        }
        composeTestRule.waitForIdle()

        val initialOrder = playerEngine.shuffledOrderIndices.value
        assertEquals(tracks.size, initialOrder.size)
        assertEquals((0 until tracks.size).toSet(), initialOrder.toSet())
        assertEquals("loadPlaylist in shuffle mode must start shuffle order at selected index", 4, initialOrder.first())

        // Manually selecting another track in original order mode must regenerate shuffle order starting at that track
        composeTestRule.runOnUiThread {
            playerEngine.skipToIndexAndReshuffle(1)
        }
        composeTestRule.waitForIdle()

        val reshuffledOrder = playerEngine.shuffledOrderIndices.value
        assertEquals(tracks.size, reshuffledOrder.size)
        assertEquals((0 until tracks.size).toSet(), reshuffledOrder.toSet())
        assertEquals("skipToIndexAndReshuffle must start new shuffle order at clicked track", 1, reshuffledOrder.first())

        // Clicking the currently playing track must keep the existing shuffle sequence untouched
        val orderBeforeSameClick = playerEngine.shuffledOrderIndices.value
        composeTestRule.runOnUiThread {
            playerEngine.skipToIndexAndReshuffle(playerEngine.currentIndex.value)
        }
        composeTestRule.waitForIdle()
        assertEquals(orderBeforeSameClick, playerEngine.shuffledOrderIndices.value)
    }

    @Test
    fun testAmePlayerEngine_restoreInShuffleMode_startsShuffleOrderAtRestoredTrack() {
        val tracks = (0 until 10).map { idx ->
            PlayableMedia.LocalNcm(
                id = "restore_shuffle_$idx",
                title = "Restore Track $idx",
                artist = "Artist $idx",
                album = "Album $idx",
                uri = "file:///storage/emulated/0/Music/restore_$idx.flac",
                format = AudioFormat.FLAC,
                isNcm = false
            )
        }
        val expectedRestoredIndex = 6
        composeTestRule.runOnUiThread {
            if (!playerEngine.shuffleEnabled.value) {
                playerEngine.toggleShuffle()
            }
            playerEngine.loadPlaylist(tracks, startIndex = expectedRestoredIndex)
        }
        composeTestRule.waitUntil(timeoutMillis = 3_000L) {
            ThemePrefs.lastPlaybackPlaylistJson.isNotBlank() &&
                ThemePrefs.lastPlaybackIndex == expectedRestoredIndex &&
                ThemePrefs.playbackShuffleEnabled
        }

        // Simulate app restart by releasing the previous engine (and its SimpleCache lock)
        // before creating a new AmePlayerEngine instance
        composeTestRule.runOnUiThread {
            playerEngine.release()
        }
        composeTestRule.waitForIdle()

        var restartedEngine: AmePlayerEngine? = null
        try {
            composeTestRule.runOnUiThread {
                restartedEngine = AmePlayerEngine(context, ncmApi, usbAudioManager, sessionManager)
            }
            composeTestRule.waitForIdle()

            val restored = restartedEngine!!
            assertTrue(restored.shuffleEnabled.value)
            assertEquals(expectedRestoredIndex, restored.currentIndex.value)
            assertEquals(tracks[expectedRestoredIndex].id, restored.currentMedia.value?.id)

            val restoredOrder = restored.shuffledOrderIndices.value
            assertEquals(tracks.size, restoredOrder.size)
            assertEquals((0 until tracks.size).toSet(), restoredOrder.toSet())
            assertEquals(
                "Restored shuffle queue must start at the last played track",
                expectedRestoredIndex,
                restoredOrder.first()
            )
            val timelineOrder = AmePlayerEngine.computeShuffledOrderIndices(restored.player.currentTimeline)
            assertEquals(timelineOrder, restoredOrder)
        } finally {
            composeTestRule.runOnUiThread {
                restartedEngine?.release()
            }
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h1200dp")
    fun testPortraitPlayQueue_respectsSettingsOrder_iconOnlyModeButton_andReshufflesInOriginalMode() {
        val tracks = listOf(
            PlayableMedia.LocalNcm(id = "a", title = "Track Alpha", artist = "Artist", album = "Album", uri = "file:///a.flac", format = AudioFormat.FLAC, isNcm = false),
            PlayableMedia.LocalNcm(id = "b", title = "Track Beta", artist = "Artist", album = "Album", uri = "file:///b.flac", format = AudioFormat.FLAC, isNcm = false),
            PlayableMedia.LocalNcm(id = "c", title = "Track Gamma", artist = "Artist", album = "Album", uri = "file:///c.flac", format = AudioFormat.FLAC, isNcm = false),
            PlayableMedia.LocalNcm(id = "d", title = "Track Delta", artist = "Artist", album = "Album", uri = "file:///d.flac", format = AudioFormat.FLAC, isNcm = false)
        )
        val fakePlayer = FakeShuffleQueuePlayer(
            tracks = tracks,
            initialIndex = 2,
            initialShuffle = true,
            initialShuffledOrder = listOf(2, 0, 3, 1)
        )

        // Default setting is OFF -> displays actual shuffled playback order [c, a, d, b]
        assertFalse(ThemePrefs.shuffleQueueUseOriginalOrder)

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

        composeTestRule.onNodeWithTag("btn_open_queue").performClick()
        composeTestRule.mainClock.advanceTimeBy(600)
        composeTestRule.waitForIdle()

        // Segmented toggle bar is removed from queue (moved into APP Settings)
        assertEquals(
            0,
            composeTestRule.onAllNodesWithTag("play_queue_shuffle_order_bar", useUnmergedTree = true).fetchSemanticsNodes().size
        )
        // Icon-only play mode toggle button exists in top mini card (no text label "随机播放")
        composeTestRule.onNodeWithTag("btn_queue_play_mode", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(
            0,
            composeTestRule.onAllNodesWithText("随机播放", useUnmergedTree = true).fetchSemanticsNodes().size
        )
        composeTestRule.onNodeWithText("1 / 4", useUnmergedTree = true).assertIsDisplayed()

        val gammaActualTop = composeTestRule.onNodeWithTag("play_queue_item_c").fetchSemanticsNode().boundsInRoot.top
        val alphaActualTop = composeTestRule.onNodeWithTag("play_queue_item_a").fetchSemanticsNode().boundsInRoot.top
        val deltaActualTop = composeTestRule.onNodeWithTag("play_queue_item_d").fetchSemanticsNode().boundsInRoot.top
        val betaActualTop = composeTestRule.onNodeWithTag("play_queue_item_b").fetchSemanticsNode().boundsInRoot.top
        assertTrue("Actual order should place Track Gamma before Track Alpha", gammaActualTop < alphaActualTop)
        assertTrue("Actual order should place Track Alpha before Track Delta", alphaActualTop < deltaActualTop)
        assertTrue("Actual order should place Track Delta before Track Beta", deltaActualTop < betaActualTop)

        // Clicking Track Delta in actual order skips to original index 3 WITHOUT reshuffling
        composeTestRule.onNodeWithTag("play_queue_item_d").performClick()
        composeTestRule.waitForIdle()
        assertEquals(3, fakePlayer.lastSkippedIndex)
        assertEquals(null, fakePlayer.lastReshuffledIndex)

        // Enable "随机播放时使用原始歌单顺序" in settings -> queue switches cleanly to original order [a, b, c, d]
        ThemePrefs.shuffleQueueUseOriginalOrder = true
        composeTestRule.mainClock.advanceTimeBy(300)
        composeTestRule.waitForIdle()
        assertTrue(ThemePrefs.shuffleQueueUseOriginalOrder)
        composeTestRule.onNodeWithText("3 / 4", useUnmergedTree = true).assertIsDisplayed()

        val alphaOrigTop = composeTestRule.onNodeWithTag("play_queue_item_a").fetchSemanticsNode().boundsInRoot.top
        val betaOrigTop = composeTestRule.onNodeWithTag("play_queue_item_b").fetchSemanticsNode().boundsInRoot.top
        val gammaOrigTop = composeTestRule.onNodeWithTag("play_queue_item_c").fetchSemanticsNode().boundsInRoot.top
        val deltaOrigTop = composeTestRule.onNodeWithTag("play_queue_item_d").fetchSemanticsNode().boundsInRoot.top
        assertTrue("Original order should place Track Alpha before Track Beta", alphaOrigTop < betaOrigTop)
        assertTrue("Original order should place Track Beta before Track Gamma", betaOrigTop < gammaOrigTop)
        assertTrue("Original order should place Track Gamma before Track Delta", gammaOrigTop < deltaOrigTop)

        // Clicking current track (index 2 = Track Gamma) does NOT trigger reshuffle
        composeTestRule.onNodeWithTag("play_queue_item_c").performClick()
        composeTestRule.waitForIdle()
        assertEquals(2, fakePlayer.lastSkippedIndex)
        assertEquals(null, fakePlayer.lastReshuffledIndex)

        // Clicking another track (index 1 = Track Beta) in original order mode MUST trigger reshuffle starting at index 1
        composeTestRule.onNodeWithTag("play_queue_item_b").performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, fakePlayer.lastReshuffledIndex)
        assertEquals(1, fakePlayer.lastSkippedIndex)
    }

    @Test
    fun testCoverPaletteCache_preventsFallbackAccentFlashOnInitialComposition() {
        CoverPaletteCache.clear()
        val cachedUrl = "https://example.com/reweave_cover.jpg"
        val coverBlueSeed = Color(0xFF2B6CB0)
        val coverDarkAvg = Color(0xFF1A2230)
        CoverPaletteCache.put(
            cachedUrl,
            ExtractedCoverColors(
                seed = coverBlueSeed,
                avg = coverDarkAvg,
                topAvg = coverDarkAvg,
                bottomAvg = coverDarkAvg
            )
        )
        val track = PlayableMedia.Online(
            id = "999",
            title = "Reweave",
            artist = "Konomi Suzuki",
            album = "Reweave",
            coverUrl = cachedUrl,
            durationMs = 200_000L
        )
        var initialObservedSeed: Color? = null
        composeTestRule.setContent {
            val (_, palette, _) = rememberPlayerCoverPalette(track)
            if (initialObservedSeed == null) {
                initialObservedSeed = palette.seedColor
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(
            "Player palette must initialize immediately from cached cover seed without flashing default accent color",
            coverBlueSeed,
            initialObservedSeed
        )
        CoverPaletteCache.clear()
    }

    @Test
    @Config(qualifiers = "w400dp-h1200dp")
    fun testMainScreen_playQueueDrawer_updatesSystemBarAppearanceOnExpandAndRestoresOnDismiss() {
        ThemePrefs.themeMode = ThemePrefs.THEME_LIGHT
        ThemePrefs.playerBlurCoverBackground = true
        val track = PlayableMedia.LocalNcm(
            id = "301",
            title = "Dark Queue Track",
            artist = "Artist",
            album = "Album",
            uri = "file:///storage/emulated/0/Music/dark.flac",
            format = AudioFormat.FLAC,
            isNcm = false
        )
        composeTestRule.runOnUiThread {
            playerEngine.loadPlaylist(listOf(track), startIndex = 0)
        }
        val barController = SystemBarAppearanceController()
        composeTestRule.setContent {
            CompositionLocalProvider(LocalSystemBarAppearanceController provides barController) {
                MainScreen(playerEngine = playerEngine)
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(null, barController.activeOverrideOrNull())

        // Expand play queue drawer from MainScreen -> dark queue background requires light status bar icons (isLightStatusBars = false)
        composeTestRule.onNodeWithTag("mini_player_queue").performClick()
        composeTestRule.mainClock.advanceTimeBy(600)
        composeTestRule.waitForIdle()

        val activeOverride = barController.activeOverrideOrNull()
        assertTrue("Expanding queue drawer should register a system bar override", activeOverride != null)
        assertFalse(
            "Dark blurred play queue sheet must use light status bar icons (isLightStatusBars = false)",
            activeOverride!!.isLightStatusBars
        )

        // Dismiss drawer -> override must clear so light MainScreen status bar icons restore
        composeTestRule.onNodeWithTag("play_queue_pull_handle").performClick()
        composeTestRule.mainClock.advanceTimeBy(600)
        composeTestRule.waitForIdle()
        assertEquals(null, barController.activeOverrideOrNull())
    }

    @Test
    fun testResolveScreenTopCornerRadiusPx_isNonNegativeAndSafe() {
        val px = resolveScreenTopCornerRadiusPx(context, null)
        assertTrue("Resolved screen corner radius px must be non-negative", px >= 0)
    }

    @Test
    fun testShouldShowDrawerTopCorners_revealsOnTransitionOrPull_andFillsWhenSettled() {
        // Enter / exit transition (not settled visible) -> top corners revealed
        assertTrue(shouldShowDrawerTopCorners(isTransitionSettledVisible = false, pullOffsetPx = 0f))
        // Fully expanded & transition finished -> corners filled (clip disabled)
        assertFalse(shouldShowDrawerTopCorners(isTransitionSettledVisible = true, pullOffsetPx = 0f))
        assertFalse(shouldShowDrawerTopCorners(isTransitionSettledVisible = true, pullOffsetPx = 0.5f))
        // User drags top handle downward -> top corners revealed
        assertTrue(shouldShowDrawerTopCorners(isTransitionSettledVisible = true, pullOffsetPx = 1f))
        assertTrue(shouldShowDrawerTopCorners(isTransitionSettledVisible = true, pullOffsetPx = 48f))
    }
}

private class FakeShuffleQueuePlayer(
    tracks: List<PlayableMedia>,
    initialIndex: Int,
    initialShuffle: Boolean,
    initialShuffledOrder: List<Int>
) : PlayerState, PlayerController {
    override val currentMedia = MutableStateFlow<PlayableMedia?>(tracks.getOrNull(initialIndex))
    override val isPlaying = MutableStateFlow(false)
    override val playbackState = MutableStateFlow(PlaybackState.READY)
    override val currentPositionMs = MutableStateFlow(0L)
    override val durationMs = MutableStateFlow(180_000L)
    override val volume = MutableStateFlow(1f)
    override val repeatMode = MutableStateFlow(RepeatMode.OFF)
    override val shuffleEnabled = MutableStateFlow(initialShuffle)
    override val playlist = MutableStateFlow(tracks)
    override val shuffledOrderIndices = MutableStateFlow(initialShuffledOrder)
    override val currentIndex = MutableStateFlow(initialIndex)
    override val error = MutableStateFlow<String?>(null)
    override val audioFormatInfo = MutableStateFlow(AudioFormatInfo())
    override val isUsbExclusiveMode = MutableStateFlow(false)
    override val connectedUsbDeviceName = MutableStateFlow<String?>(null)
    override val usbUacVersion = MutableStateFlow<String?>("未连接")
    override val usbDeviceDetails = MutableStateFlow<UsbDeviceDetails?>(null)
    override val loudnessState = MutableStateFlow(LoudnessNormalizationState())

    var lastSkippedIndex: Int? = null
    var lastReshuffledIndex: Int? = null

    override fun load(media: PlayableMedia) {}
    override fun loadPlaylist(items: List<PlayableMedia>, startIndex: Int, sourceType: PlaylistSourceType) {}
    override fun play() {}
    override fun pause() {}
    override fun togglePlayPause() {}
    override fun seekTo(positionMs: Long) {}
    override fun skipToNext() {}
    override fun skipToPrevious() {}
    override fun skipToIndex(index: Int) {
        lastSkippedIndex = index
    }
    override fun skipToIndexAndReshuffle(index: Int) {
        lastReshuffledIndex = index
        lastSkippedIndex = index
    }
    override fun setRepeatMode(mode: RepeatMode) {
        repeatMode.value = mode
    }
    override fun toggleShuffle() {
        shuffleEnabled.value = !shuffleEnabled.value
    }
    override fun setVolume(volume: Float) {}
    override fun setUsbExclusiveMode(enabled: Boolean) {}
    override fun insertAsNext(media: PlayableMedia) {}
    override fun clearUrlCache() {}
    override fun release() {}
}
