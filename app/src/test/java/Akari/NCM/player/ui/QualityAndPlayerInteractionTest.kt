package Akari.NCM.player.ui

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.AudioFormatInfo
import Akari.NCM.player.core.NcmArtistBrief
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaybackState
import Akari.NCM.player.core.PlayerController
import Akari.NCM.player.core.PlayerState
import Akari.NCM.player.core.PlaylistSourceType
import Akari.NCM.player.core.QualityLevel
import Akari.NCM.player.core.RepeatMode
import Akari.NCM.player.core.UsbDeviceDetails
import Akari.NCM.player.core.UserProfile
import Akari.NCM.player.core.VipTier
import Akari.NCM.player.core.loudness.LoudnessNormalizationState
import Akari.NCM.player.data.PlaylistManager
import Akari.NCM.player.data.SearchHistoryManager
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.data.UsbAudioManager
import Akari.NCM.player.data.UserSessionManager
import Akari.NCM.player.player.AmePlayerEngine
import Akari.NCM.player.ui.screen.PlayerScreen
import Akari.NCM.player.ui.screen.SearchScreen
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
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

private class TestPlayerStateController(
    track: PlayableMedia,
    formatInfo: AudioFormatInfo = AudioFormatInfo()
) : PlayerState, PlayerController {
    override val currentMedia = MutableStateFlow<PlayableMedia?>(track)
    override val isPlaying = MutableStateFlow(false)
    override val playbackState = MutableStateFlow(PlaybackState.READY)
    override val currentPositionMs = MutableStateFlow(15_000L)
    override val durationMs = MutableStateFlow(210_000L)
    override val volume = MutableStateFlow(1f)
    override val repeatMode = MutableStateFlow(RepeatMode.OFF)
    override val shuffleEnabled = MutableStateFlow(false)
    override val playlist = MutableStateFlow(listOf(track))
    override val currentIndex = MutableStateFlow(0)
    override val error = MutableStateFlow<String?>(null)
    override val audioFormatInfo = MutableStateFlow(formatInfo)
    override val isUsbExclusiveMode = MutableStateFlow(false)
    override val connectedUsbDeviceName = MutableStateFlow<String?>(null)
    override val usbUacVersion = MutableStateFlow<String?>("未连接")
    override val usbDeviceDetails = MutableStateFlow<UsbDeviceDetails?>(null)
    override val loudnessState = MutableStateFlow(LoudnessNormalizationState())
    override val playlistSourceType = MutableStateFlow(PlaylistSourceType.ONLINE)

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
    override fun requestUsbPermission() {}
    override fun insertAsNext(media: PlayableMedia) {}
    override fun clearUrlCache() {}
    override fun release() {}
}

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QualityAndPlayerInteractionTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var sessionManager: UserSessionManager
    private lateinit var playlistManager: PlaylistManager
    private lateinit var searchHistoryManager: SearchHistoryManager
    private lateinit var ncmApi: NcmApi

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("ame_theme_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("ame_ncm_session", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("ame_search_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("app_logger_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "custom_playlists.json").delete()

        AppLogger.init(context)
        ThemePrefs.init(context)
        sessionManager = UserSessionManager(context)
        sessionManager.clearSession()
        playlistManager = PlaylistManager(context)
        searchHistoryManager = SearchHistoryManager(context)
        ncmApi = NcmApi(sessionManager)
    }

    @Test
    fun testQualityLevel_displayLabelFor_mapsAllKnownAndFallbackValues() {
        assertEquals(QualityLevel.STANDARD.label, QualityLevel.displayLabelFor("standard"))
        assertEquals("较高音质 (192k)", QualityLevel.displayLabelFor("higher"))
        assertEquals(QualityLevel.EXHIGH.label, QualityLevel.displayLabelFor("exhigh"))
        assertEquals(QualityLevel.LOSSLESS.label, QualityLevel.displayLabelFor("lossless"))
        assertEquals(QualityLevel.HIRES.label, QualityLevel.displayLabelFor("HIRES"))
        assertEquals(QualityLevel.JYEFFECT.label, QualityLevel.displayLabelFor("jyeffect"))
        assertEquals("高清臻音", QualityLevel.displayLabelFor("jyeffect"))
        assertEquals(QualityLevel.VIVID.label, QualityLevel.displayLabelFor("vivid"))
        assertEquals("臻音全景音", QualityLevel.displayLabelFor("vivid"))
        assertEquals(QualityLevel.JYMASTER.label, QualityLevel.displayLabelFor("jymaster"))
        assertEquals(QualityLevel.SKY.label, QualityLevel.displayLabelFor("sky"))
        assertEquals(QualityLevel.DOLBY.label, QualityLevel.displayLabelFor("dolby"))
        assertEquals("custom_raw", QualityLevel.displayLabelFor("custom_raw"))
        assertEquals(QualityLevel.EXHIGH.label, QualityLevel.displayLabelFor(null))
        assertEquals(QualityLevel.EXHIGH.label, QualityLevel.displayLabelFor("   "))

        // Display ordering: special qualities on top, normal qualities ordered high-to-low
        assertEquals(
            listOf(
                QualityLevel.DOLBY,
                QualityLevel.VIVID,
                QualityLevel.SKY,
                QualityLevel.JYMASTER,
                QualityLevel.JYEFFECT,
                QualityLevel.HIRES,
                QualityLevel.LOSSLESS,
                QualityLevel.EXHIGH,
                QualityLevel.STANDARD
            ),
            QualityLevel.DISPLAY_ORDERED
        )
    }

    @Test
    fun testUserSessionManager_getEffectiveQualityLevel_clampsByVipTier() {
        sessionManager.saveQualityLevel(QualityLevel.JYMASTER)
        assertEquals(QualityLevel.EXHIGH, sessionManager.getEffectiveQualityLevel())

        sessionManager.saveCookie("MUSIC_U=test_token;")
        sessionManager.saveUserProfile(UserProfile(userId = 1L, nickname = "Free", vipType = 0))
        assertEquals(VipTier.NONE, sessionManager.getUserProfile()?.vipTier)
        assertEquals(QualityLevel.EXHIGH, sessionManager.getEffectiveQualityLevel())

        sessionManager.saveUserProfile(UserProfile(userId = 2L, nickname = "VipUser", vipType = 11, redVipLevel = 3))
        assertEquals(VipTier.VIP, sessionManager.getUserProfile()?.vipTier)

        // NetEase profile.vipType can be 110 even when SVIP (redplus) has expired; isSvip = false must remain VIP
        sessionManager.saveUserProfile(UserProfile(userId = 2L, nickname = "VipUser110", vipType = 110, isSvip = false, redVipLevel = 7))
        assertEquals(VipTier.VIP, sessionManager.getUserProfile()?.vipTier)
        assertEquals(QualityLevel.JYEFFECT, sessionManager.getEffectiveQualityLevel())

        // VIP account unlocks JYEFFECT (高清臻音), HIRES, and LOSSLESS
        for (vipQuality in listOf(QualityLevel.JYEFFECT, QualityLevel.HIRES, QualityLevel.LOSSLESS)) {
            assertEquals(VipTier.VIP, vipQuality.requiredVipTier)
            sessionManager.saveQualityLevel(vipQuality)
            assertEquals(vipQuality, sessionManager.getEffectiveQualityLevel())
        }

        // VIP account must NOT unlock SVIP qualities (DOLBY, VIVID, SKY, JYMASTER)
        for (svipQuality in listOf(QualityLevel.DOLBY, QualityLevel.VIVID, QualityLevel.SKY, QualityLevel.JYMASTER)) {
            assertEquals(VipTier.SVIP, svipQuality.requiredVipTier)
            sessionManager.saveQualityLevel(svipQuality)
            assertEquals(QualityLevel.JYEFFECT, sessionManager.getEffectiveQualityLevel())
        }

        sessionManager.saveQualityLevel(QualityLevel.LOSSLESS)
        assertEquals(QualityLevel.LOSSLESS, sessionManager.getEffectiveQualityLevel())

        sessionManager.saveUserProfile(UserProfile(userId = 3L, nickname = "SvipUser", vipType = 11, isSvip = true, redVipLevel = 7))
        assertEquals(VipTier.SVIP, sessionManager.getUserProfile()?.vipTier)
        for (svipQuality in listOf(QualityLevel.DOLBY, QualityLevel.VIVID, QualityLevel.SKY, QualityLevel.JYMASTER)) {
            sessionManager.saveQualityLevel(svipQuality)
            assertEquals(svipQuality, sessionManager.getEffectiveQualityLevel())
        }
    }

    @Test
    fun testNcmApi_qualityFallbackOrder_normalAndConfigurableSpecialChains() {
        // Normal chain: 超清母带 > 高清臻音 > Hi-Res > 无损 > 极高 > 标准
        assertEquals(
            listOf(
                QualityLevel.JYMASTER,
                QualityLevel.JYEFFECT,
                QualityLevel.HIRES,
                QualityLevel.LOSSLESS,
                QualityLevel.EXHIGH,
                QualityLevel.STANDARD
            ),
            NcmApi.qualityFallbackOrder(QualityLevel.JYMASTER)
        )
        assertEquals(
            listOf(
                QualityLevel.JYEFFECT,
                QualityLevel.HIRES,
                QualityLevel.LOSSLESS,
                QualityLevel.EXHIGH,
                QualityLevel.STANDARD
            ),
            NcmApi.qualityFallbackOrder(QualityLevel.JYEFFECT)
        )
        assertEquals(
            listOf(QualityLevel.HIRES, QualityLevel.LOSSLESS, QualityLevel.EXHIGH, QualityLevel.STANDARD),
            NcmApi.qualityFallbackOrder(QualityLevel.HIRES)
        )
        assertEquals(
            listOf(QualityLevel.LOSSLESS, QualityLevel.EXHIGH, QualityLevel.STANDARD),
            NcmApi.qualityFallbackOrder(QualityLevel.LOSSLESS)
        )
        assertEquals(
            listOf(QualityLevel.EXHIGH, QualityLevel.STANDARD),
            NcmApi.qualityFallbackOrder(QualityLevel.EXHIGH)
        )
        assertEquals(
            listOf(QualityLevel.STANDARD),
            NcmApi.qualityFallbackOrder(QualityLevel.STANDARD)
        )

        // Special chain: 杜比全景音 > 臻音全景音 > 沉浸环绕音 + user-selected normal fallback start
        // Example: DOLBY + Hi-Res -> 杜比全景音 > 臻音全景音 > 沉浸环绕音 > Hi-Res > 无损 > 极高 > 标准
        assertEquals(
            listOf(
                QualityLevel.DOLBY,
                QualityLevel.VIVID,
                QualityLevel.SKY,
                QualityLevel.HIRES,
                QualityLevel.LOSSLESS,
                QualityLevel.EXHIGH,
                QualityLevel.STANDARD
            ),
            NcmApi.qualityFallbackOrder(QualityLevel.DOLBY, QualityLevel.HIRES)
        )
        // DOLBY + 高清臻音
        assertEquals(
            listOf(
                QualityLevel.DOLBY,
                QualityLevel.VIVID,
                QualityLevel.SKY,
                QualityLevel.JYEFFECT,
                QualityLevel.HIRES,
                QualityLevel.LOSSLESS,
                QualityLevel.EXHIGH,
                QualityLevel.STANDARD
            ),
            NcmApi.qualityFallbackOrder(QualityLevel.DOLBY, QualityLevel.JYEFFECT)
        )
        // VIVID + 无损
        assertEquals(
            listOf(
                QualityLevel.VIVID,
                QualityLevel.SKY,
                QualityLevel.LOSSLESS,
                QualityLevel.EXHIGH,
                QualityLevel.STANDARD
            ),
            NcmApi.qualityFallbackOrder(QualityLevel.VIVID, QualityLevel.LOSSLESS)
        )
        // SKY + 高清臻音
        assertEquals(
            listOf(
                QualityLevel.SKY,
                QualityLevel.JYEFFECT,
                QualityLevel.HIRES,
                QualityLevel.LOSSLESS,
                QualityLevel.EXHIGH,
                QualityLevel.STANDARD
            ),
            NcmApi.qualityFallbackOrder(QualityLevel.SKY, QualityLevel.JYEFFECT)
        )
    }

    @Test
    fun testNcmApi_parseVipEntitlement_requiresActiveRedplusSvipCodeAndExpiry() {
        val now = 1_700_000_000_000L
        // Regular VIP account: redplus object present with vipCode == 0 and expireTime == 0
        val regularVipJson = Json.parseToJsonElement(
            """
            {
              "code": 200,
              "data": {
                "redVipLevel": 5,
                "associator": { "vipCode": 100, "expireTime": ${now + 86_400_000L}, "vipLevel": 5 },
                "redplus": { "vipCode": 0, "expireTime": 0, "vipLevel": 0 }
              }
            }
            """.trimIndent()
        ).jsonObject
        val (vipIsSvip, vipLevel) = NcmApi.parseVipEntitlement(regularVipJson, nowMs = now)
        assertFalse(vipIsSvip)
        assertEquals(5, vipLevel)

        // Regular VIP (e.g. student package) with future redplus.expireTime but non-SVIP vipCode (220/0)
        val nonSvipCodeWithFutureExpireJson = Json.parseToJsonElement(
            """
            {
              "code": 200,
              "data": {
                "redVipLevel": 7,
                "associator": { "vipCode": 100, "expireTime": ${now + 86_400_000L}, "vipLevel": 7 },
                "redplus": { "vipCode": 220, "expireTime": ${now + 86_400_000L}, "vipLevel": 7 }
              }
            }
            """.trimIndent()
        ).jsonObject
        val (nonSvipCodeResult, nonSvipCodeLevel) = NcmApi.parseVipEntitlement(nonSvipCodeWithFutureExpireJson, nowMs = now)
        assertFalse(nonSvipCodeResult)
        assertEquals(7, nonSvipCodeLevel)

        // redplus with vipCode == 300 and future expireTime but vipLevel == 0 (inactive)
        val zeroLevelRedplusJson = Json.parseToJsonElement(
            """
            {
              "code": 200,
              "data": {
                "redVipLevel": 7,
                "redplus": { "vipCode": 300, "expireTime": ${now + 86_400_000L}, "vipLevel": 0 }
              }
            }
            """.trimIndent()
        ).jsonObject
        assertFalse(NcmApi.parseVipEntitlement(zeroLevelRedplusJson, nowMs = now).first)

        // vipRights.redplus with rights == false must not be treated as SVIP
        val rightsFalseJson = Json.parseToJsonElement(
            """
            {
              "code": 200,
              "data": {
                "vipRights": {
                  "redVipLevel": 7,
                  "redplus": { "vipCode": 300, "rights": false, "expireTime": ${now + 86_400_000L} }
                }
              }
            }
            """.trimIndent()
        ).jsonObject
        assertFalse(NcmApi.parseVipEntitlement(rightsFalseJson, nowMs = now).first)

        // Server data.now ahead of device clock: expireTime <= data.now must be treated as expired
        val serverNowExpiredJson = Json.parseToJsonElement(
            """
            {
              "code": 200,
              "data": {
                "now": ${now + 10_000L},
                "redVipLevel": 7,
                "redplus": { "vipCode": 300, "expireTime": ${now + 5_000L}, "vipLevel": 7 }
              }
            }
            """.trimIndent()
        ).jsonObject
        assertFalse(NcmApi.parseVipEntitlement(serverNowExpiredJson, nowMs = now).first)

        // Expired SVIP account
        val expiredSvipJson = Json.parseToJsonElement(
            """
            {
              "code": 200,
              "data": {
                "redVipLevel": 6,
                "redplus": { "vipCode": 300, "expireTime": ${now - 1000L}, "vipLevel": 6 }
              }
            }
            """.trimIndent()
        ).jsonObject
        assertFalse(NcmApi.parseVipEntitlement(expiredSvipJson, nowMs = now).first)

        // Active SVIP account: vipCode == 300, future expireTime, positive vipLevel
        val activeSvipJson = Json.parseToJsonElement(
            """
            {
              "code": 200,
              "data": {
                "userId": 42,
                "now": $now,
                "redVipLevel": 7,
                "redplus": { "vipCode": 300, "expireTime": ${now + 86_400_000L}, "vipLevel": 7 }
              }
            }
            """.trimIndent()
        ).jsonObject
        val (svipIsSvip, svipLevel) = NcmApi.parseVipEntitlement(activeSvipJson, nowMs = now, expectedUserId = 42L)
        assertTrue(svipIsSvip)
        assertEquals(7, svipLevel)

        // Mismatched userId must be rejected
        assertFalse(NcmApi.parseVipEntitlement(activeSvipJson, nowMs = now, expectedUserId = 99L).first)
    }

    @Test
    fun testUserSessionManager_legacyCachedProfile_clearsStaleSvipFlag() {
        val prefs = context.getSharedPreferences("ncm_user_session", Context.MODE_PRIVATE)
        // Simulate legacy SharedPreferences JSON saved before entitlementVersion
        prefs.edit().putString(
            "user_profile",
            """{"userId":123,"nickname":"LegacyVip","vipType":11,"isSvip":true,"redVipLevel":7}"""
        ).commit()

        val loaded = sessionManager.getUserProfile()
        assertEquals(VipTier.VIP, loaded?.vipTier)
        assertFalse(loaded?.isSvip ?: true)

        // Simulate v2 cached profile saved before vipCode == 300 check (CURRENT_ENTITLEMENT_VERSION == 3)
        prefs.edit().putString(
            "user_profile",
            """{"userId":123,"nickname":"LegacyV2Vip","vipType":11,"isSvip":true,"redVipLevel":7,"entitlementVersion":2}"""
        ).commit()
        val loadedV2 = sessionManager.getUserProfile()
        assertEquals(VipTier.VIP, loadedV2?.vipTier)
        assertFalse(loadedV2?.isSvip ?: true)

        // Newly saved SVIP profile includes CURRENT_ENTITLEMENT_VERSION (3) and keeps SVIP
        sessionManager.saveUserProfile(UserProfile(userId = 123L, nickname = "RealSvip", vipType = 11, isSvip = true, redVipLevel = 7))
        val reloaded = sessionManager.getUserProfile()
        assertEquals(VipTier.SVIP, reloaded?.vipTier)
        assertTrue(reloaded?.isSvip ?: false)
    }

    @Test
    fun testSearchScreen_livePreviewTypingAndSubmitCoordination() {
        searchHistoryManager.addSearchQuery("历史歌曲")
        val usbAudioManager = UsbAudioManager(context)
        val engine = AmePlayerEngine(context, ncmApi, usbAudioManager, sessionManager)
        val inputStates = mutableListOf<Boolean>()

        try {
            composeTestRule.setContent {
                SearchScreen(
                    playerState = engine,
                    playerController = engine,
                    ncmApi = ncmApi,
                    playlistManager = playlistManager,
                    searchHistoryManager = searchHistoryManager,
                    onBack = {},
                    onSongActionClick = { _, _ -> },
                    onInputProgressChanged = { inputStates.add(it) }
                )
            }

            composeTestRule.onNodeWithText("历史歌曲").assertIsDisplayed()

            // Focus and type into search field -> enters live typing preview state
            val searchField = composeTestRule.onNodeWithText("搜索歌曲、专辑、歌手、歌词...")
            searchField.performClick()
            searchField.performTextInput("Lemon")
            composeTestRule.waitForIdle()

            // Exits search history into live preview state
            composeTestRule.onNodeWithText("历史歌曲").assertDoesNotExist()
            assertTrue(inputStates.lastOrNull() == true)

            // Submitting search clears input-in-progress state
            composeTestRule.onNodeWithText("Lemon").performImeAction()
            composeTestRule.waitForIdle()
            assertTrue(inputStates.lastOrNull() == false)
        } finally {
            engine.release()
        }
    }

    @Test
    fun testPlayerScreen_favoriteButton_togglesPlaylistFavorite() {
        val track = PlayableMedia.Online(
            id = "9001",
            title = "Test Track",
            artist = "Artist One",
            album = "Test Album",
            durationMs = 210_000L
        )
        val controller = TestPlayerStateController(track)
        controller.playlistSourceType.value = PlaylistSourceType.ONLINE

        composeTestRule.setContent {
            PlayerScreen(
                playerState = controller,
                playerController = controller,
                ncmApi = ncmApi,
                playlistManager = playlistManager,
                onBackClick = {},
                onAddToPlaylistClick = {},
                onToggleQueueClick = {}
            )
        }

        assertFalse(playlistManager.isFavorite("9001"))

        composeTestRule.onNodeWithTag("btn_favorite_song").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        assertTrue(playlistManager.isFavorite("9001"))
        assertTrue(playlistManager.playlists.value.isEmpty())

        val encFile = File(context.filesDir, "cloud_favorites_aes256.enc")
        assertTrue(encFile.exists())
        val rawBytes = encFile.readBytes()
        assertTrue(rawBytes.size > 16)
        assertEquals("ACF2", rawBytes.copyOfRange(0, 4).decodeToString())
        assertFalse(rawBytes.decodeToString().contains("9001"))

        val reloadedManager = PlaylistManager(context)
        assertTrue(reloadedManager.isFavorite("9001"))

        composeTestRule.onNodeWithTag("btn_favorite_song").performClick()
        composeTestRule.waitForIdle()
        assertFalse(playlistManager.isFavorite("9001"))

        controller.playlistSourceType.value = PlaylistSourceType.LOCAL
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("btn_favorite_song").assertDoesNotExist()
    }

    @Test
    fun testPlayerScreen_multiArtistSelectorBox_andSingleArtistDirectNavigation() {
        val multiArtistTrack = PlayableMedia.Online(
            id = "9002",
            title = "Collab Track",
            artist = "米津玄师 / DAOKO",
            album = "THANK YOU BLUE",
            albumId = 5001L,
            artistsList = listOf(
                NcmArtistBrief(id = 101L, name = "米津玄师"),
                NcmArtistBrief(id = 102L, name = "DAOKO")
            ),
            durationMs = 210_000L
        )
        val controller = TestPlayerStateController(multiArtistTrack)
        var navigatedArtist: NcmArtistBrief? = null

        composeTestRule.setContent {
            PlayerScreen(
                playerState = controller,
                playerController = controller,
                ncmApi = ncmApi,
                playlistManager = playlistManager,
                onBackClick = {},
                onAddToPlaylistClick = {},
                onToggleQueueClick = {},
                onNavigateToArtist = { navigatedArtist = it }
            )
        }

        composeTestRule.onNodeWithTag("player_artist_click").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("player_artist_selector_box").assertIsDisplayed()
        composeTestRule.onNodeWithText("选择歌手").assertIsDisplayed()

        composeTestRule.mainClock.autoAdvance = false
        try {
            composeTestRule.onNodeWithText("DAOKO").performClick()
            repeat(5) {
                composeTestRule.mainClock.advanceTimeBy(100L)
                composeTestRule.mainClock.advanceTimeByFrame()
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            }

            assertEquals(NcmArtistBrief(id = 102L, name = "DAOKO"), navigatedArtist)
            assertTrue(composeTestRule.onAllNodesWithTag("player_artist_selector_box").fetchSemanticsNodes().isEmpty())
        } finally {
            composeTestRule.mainClock.autoAdvance = true
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h1600dp")
    fun testPlayerScreen_playbackStatus_displaysActualQualityLevel() {
        val cloudTrack = PlayableMedia.Online(
            id = "9003",
            title = "Hi-Res Track",
            artist = "Studio Artist",
            album = "Master Album",
            durationMs = 240_000L
        )
        val controller = TestPlayerStateController(
            track = cloudTrack,
            formatInfo = AudioFormatInfo(
                bitrateKbps = 2304,
                sampleRateHz = 96000,
                bitDepthBits = 24,
                mimeType = "audio/flac",
                fileSizeBytes = 42_000_000L,
                qualityLevel = "hires"
            )
        )

        composeTestRule.setContent {
            PlayerScreen(
                playerState = controller,
                playerController = controller,
                ncmApi = ncmApi,
                playlistManager = playlistManager,
                onBackClick = {},
                onAddToPlaylistClick = {},
                onToggleQueueClick = {}
            )
        }

        composeTestRule.onNodeWithTag("btn_quick_functions").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("播放状态").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("quick_submenu_playback_status", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("云端在线 (Cloud) · Hi-Res 高解析", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("实际音质层级", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Hi-Res 高解析 (hires)", useUnmergedTree = true).assertIsDisplayed()
    }
}
