package Akari.NCM.player.data

import Akari.NCM.player.api.AvailableSongQuality
import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.api.ResolvedSongUrl
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.AudioFormat
import Akari.NCM.player.core.AudioFormatInfo
import Akari.NCM.player.core.AudioQualityBadge
import Akari.NCM.player.core.AudioQualityClassifier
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
import Akari.NCM.player.ui.component.PLAYER_BLUR_BG_TRANSITION_MS
import Akari.NCM.player.ui.component.PlayerBackgroundLayer
import Akari.NCM.player.ui.component.pickInitialDownloadQuality
import Akari.NCM.player.ui.screen.PlayerScreen
import Akari.NCM.player.ui.screen.SettingsScreen
import Akari.NCM.player.ui.theme.SystemBarAppearanceController
import Akari.NCM.player.ui.theme.buildPlayerExpressivePalette
import Akari.NCM.player.ui.theme.computeEffectiveStatusBarColor
import Akari.NCM.player.ui.theme.extractBottomStripAverageColor
import Akari.NCM.player.ui.theme.extractTopStripAverageColor
import Akari.NCM.player.ui.theme.shouldUseDarkSystemBarIcons
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

private class FakeDownloadTestPlayer(
    track: PlayableMedia,
    formatInfo: AudioFormatInfo = AudioFormatInfo()
) : PlayerState, PlayerController {
    override val currentMedia = MutableStateFlow<PlayableMedia?>(track)
    override val isPlaying = MutableStateFlow(false)
    override val playbackState = MutableStateFlow(PlaybackState.READY)
    override val currentPositionMs = MutableStateFlow(45_000L)
    override val durationMs = MutableStateFlow(225_000L)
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

    val switchedQualities = CopyOnWriteArrayList<QualityLevel>()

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
    override fun switchCurrentTrackQuality(quality: QualityLevel) {
        switchedQualities.add(quality)
    }
    override fun insertAsNext(media: PlayableMedia) {}
    override fun clearUrlCache() {}
    override fun release() {}
}

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadAndQualityDisplayTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var sessionManager: UserSessionManager
    private lateinit var playlistManager: PlaylistManager
    private lateinit var ncmApi: NcmApi
    private lateinit var downloadsDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("ncm_user_session", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("ame_theme_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("local_folders", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "custom_playlists.json").delete()
        File(context.filesDir, "downloaded_tracks.json").delete()
        downloadsDir = File(context.cacheDir, "test_downloads").apply {
            deleteRecursively()
            mkdirs()
        }

        AppLogger.init(context)
        ThemePrefs.init(context)
        sessionManager = UserSessionManager(context)
        playlistManager = PlaylistManager(context)
        ncmApi = NcmApi(sessionManager)
    }

    @Test
    fun testAudioQualityClassifier_localRules_areStrictlyMutuallyExclusiveWithZeroOverlap() {
        val cases = listOf(
            // Dolby Atmos (E-AC-3 / AC-4), even if 6ch or high bitrate -> ONLY DOLBY
            AudioFormatInfo(bitrateKbps = 768, sampleRateHz = 48000, bitDepthBits = 24, mimeType = "audio/eac3-joc", channels = 6) to AudioQualityBadge.DOLBY,
            AudioFormatInfo(bitrateKbps = 512, sampleRateHz = 48000, bitDepthBits = 16, mimeType = "audio/ac4", channels = 2) to AudioQualityBadge.DOLBY,
            // Non-Dolby multi-channel (5.1 / 7.1) -> ONLY SKY
            AudioFormatInfo(bitrateKbps = 3200, sampleRateHz = 96000, bitDepthBits = 24, mimeType = "audio/flac", channels = 6) to AudioQualityBadge.SKY,
            AudioFormatInfo(bitrateKbps = 640, sampleRateHz = 48000, bitDepthBits = 16, mimeType = "audio/mp4a-latm", channels = 8) to AudioQualityBadge.SKY,
            // Lossless stereo 24-bit >= 48 kHz (including 176.4/192 kHz) and DSD -> ONLY HIRES
            AudioFormatInfo(bitrateKbps = 4600, sampleRateHz = 192000, bitDepthBits = 24, mimeType = "audio/flac", channels = 2) to AudioQualityBadge.HIRES,
            AudioFormatInfo(bitrateKbps = 4200, sampleRateHz = 176400, bitDepthBits = 24, mimeType = "audio/wav", channels = 2) to AudioQualityBadge.HIRES,
            AudioFormatInfo(bitrateKbps = 2304, sampleRateHz = 96000, bitDepthBits = 24, mimeType = "audio/flac", channels = 2) to AudioQualityBadge.HIRES,
            AudioFormatInfo(bitrateKbps = 1500, sampleRateHz = 48000, bitDepthBits = 24, mimeType = "audio/flac", channels = 2) to AudioQualityBadge.HIRES,
            AudioFormatInfo(bitrateKbps = 5644, sampleRateHz = 2822400, bitDepthBits = 1, mimeType = "audio/dsf", channels = 2) to AudioQualityBadge.HIRES,
            // Lossless stereo < 24-bit OR sampleRate < 48 kHz (including 24-bit/44.1 kHz) -> ONLY LOSSLESS
            AudioFormatInfo(bitrateKbps = 1886, sampleRateHz = 44100, bitDepthBits = 24, mimeType = "audio/flac", channels = 2) to AudioQualityBadge.LOSSLESS,
            AudioFormatInfo(bitrateKbps = 1411, sampleRateHz = 44100, bitDepthBits = 24, mimeType = "audio/alac", channels = 2) to AudioQualityBadge.LOSSLESS,
            AudioFormatInfo(bitrateKbps = 950, sampleRateHz = 44100, bitDepthBits = 16, mimeType = "audio/flac", channels = 2) to AudioQualityBadge.LOSSLESS,
            AudioFormatInfo(bitrateKbps = 1411, sampleRateHz = 44100, bitDepthBits = 16, mimeType = "audio/wav", channels = 2) to AudioQualityBadge.LOSSLESS,
            // Lossy stereo partitioned by disjoint bitrate intervals
            AudioFormatInfo(bitrateKbps = 320, sampleRateHz = 44100, bitDepthBits = 16, mimeType = "audio/mpeg", channels = 2) to AudioQualityBadge.EXHIGH,
            AudioFormatInfo(bitrateKbps = 256, sampleRateHz = 44100, bitDepthBits = 16, mimeType = "audio/mp4a-latm", channels = 2) to AudioQualityBadge.EXHIGH,
            AudioFormatInfo(bitrateKbps = 192, sampleRateHz = 44100, bitDepthBits = 16, mimeType = "audio/mpeg", channels = 2) to AudioQualityBadge.HIGHER,
            AudioFormatInfo(bitrateKbps = 128, sampleRateHz = 44100, bitDepthBits = 16, mimeType = "audio/mpeg", channels = 2) to AudioQualityBadge.STANDARD
        )

        for ((info, expected) in cases) {
            val snapshot = AudioQualityClassifier.buildLocalFeatureSnapshot(info)
            val matchedRules = AudioQualityClassifier.localRules.filter { it.matches(snapshot) }
            assertEquals("Expected exactly 1 non-overlapping rule for $info, got ${matchedRules.map { it.badge }}", 1, matchedRules.size)
            assertEquals("Unexpected badge for $info", expected, matchedRules.first().badge)
        }
    }

    @Test
    fun testLocalAudioFileInspector_parsesFlacWavMp3HeadersAccurately() {
        // 1. 16-bit / 44.1 kHz / 2ch FLAC -> LOSSLESS
        val flac16 = buildSyntheticFlacBytes(sampleRate = 44100, channels = 2, bitsPerSample = 16, totalSamples = 44100L * 180L)
        val info16 = LocalAudioFileInspector.parseAudioStreamInfo(ByteArrayInputStream(flac16), fileSizeBytes = 20_000_000L)
        assertNotNull(info16)
        assertEquals(16, info16!!.bitDepthBits)
        assertEquals(44100, info16.sampleRateHz)
        assertEquals(2, info16.channels)
        assertEquals("audio/flac", info16.mimeType)
        assertEquals(AudioQualityBadge.LOSSLESS, AudioQualityClassifier.classifyLocal(info16))

        // 2. 24-bit / 96 kHz / 2ch FLAC -> HIRES
        val flac24 = buildSyntheticFlacBytes(sampleRate = 96000, channels = 2, bitsPerSample = 24, totalSamples = 96000L * 180L)
        val info24 = LocalAudioFileInspector.parseAudioStreamInfo(ByteArrayInputStream(flac24), fileSizeBytes = 55_000_000L)
        assertNotNull(info24)
        assertEquals(24, info24!!.bitDepthBits)
        assertEquals(96000, info24.sampleRateHz)
        assertEquals(AudioQualityBadge.HIRES, AudioQualityClassifier.classifyLocal(info24))

        // 3. 24-bit / 192 kHz / 2ch FLAC -> HIRES (no artificial 176.4 kHz cap on physical Hi-Res)
        val flacMaster = buildSyntheticFlacBytes(sampleRate = 192000, channels = 2, bitsPerSample = 24, totalSamples = 192000L * 180L)
        val infoMaster = LocalAudioFileInspector.parseAudioStreamInfo(ByteArrayInputStream(flacMaster), fileSizeBytes = 110_000_000L)
        assertNotNull(infoMaster)
        assertEquals(24, infoMaster!!.bitDepthBits)
        assertEquals(192000, infoMaster.sampleRateHz)
        assertEquals(AudioQualityBadge.HIRES, AudioQualityClassifier.classifyLocal(infoMaster))

        // 3b. 24-bit / 44.1 kHz / 2ch FLAC -> LOSSLESS (must NOT be misclassified as Hi-Res)
        val flac24_44 = buildSyntheticFlacBytes(sampleRate = 44100, channels = 2, bitsPerSample = 24, totalSamples = 44100L * 121L)
        val info24_44 = LocalAudioFileInspector.parseAudioStreamInfo(ByteArrayInputStream(flac24_44), fileSizeBytes = 28_570_940L)
        assertNotNull(info24_44)
        assertEquals(24, info24_44!!.bitDepthBits)
        assertEquals(44100, info24_44.sampleRateHz)
        assertEquals(AudioQualityBadge.LOSSLESS, AudioQualityClassifier.classifyLocal(info24_44))

        // 4. 24-bit / 48 kHz / 6ch FLAC -> SKY (surround)
        val flacSurround = buildSyntheticFlacBytes(sampleRate = 48000, channels = 6, bitsPerSample = 24, totalSamples = 48000L * 180L)
        val infoSurround = LocalAudioFileInspector.parseAudioStreamInfo(ByteArrayInputStream(flacSurround), fileSizeBytes = 60_000_000L)
        assertNotNull(infoSurround)
        assertEquals(6, infoSurround!!.channels)
        assertEquals(AudioQualityBadge.SKY, AudioQualityClassifier.classifyLocal(infoSurround))

        // 5. WAV 24-bit / 96 kHz -> HIRES
        val wav24 = buildSyntheticWavBytes(sampleRate = 96000, channels = 2, bitsPerSample = 24)
        val wavInfo = LocalAudioFileInspector.parseAudioStreamInfo(ByteArrayInputStream(wav24), fileSizeBytes = 40_000_000L)
        assertNotNull(wavInfo)
        assertEquals(24, wavInfo!!.bitDepthBits)
        assertEquals(96000, wavInfo.sampleRateHz)
        assertEquals(AudioQualityBadge.HIRES, AudioQualityClassifier.classifyLocal(wavInfo))

        // 6. MP3 128k / 320k -> STANDARD / EXHIGH
        val mp3_128 = buildSyntheticMp3Bytes(bitrateIndex = 9) // 128 kbps
        val info128 = LocalAudioFileInspector.parseAudioStreamInfo(ByteArrayInputStream(mp3_128), fileSizeBytes = 3_000_000L)
        assertNotNull(info128)
        assertEquals(128, info128!!.bitrateKbps)
        assertEquals(AudioQualityBadge.STANDARD, AudioQualityClassifier.classifyLocal(info128))

        val mp3_320 = buildSyntheticMp3Bytes(bitrateIndex = 14) // 320 kbps
        val info320 = LocalAudioFileInspector.parseAudioStreamInfo(ByteArrayInputStream(mp3_320), fileSizeBytes = 8_000_000L)
        assertNotNull(info320)
        assertEquals(320, info320!!.bitrateKbps)
        assertEquals(AudioQualityBadge.EXHIGH, AudioQualityClassifier.classifyLocal(info320))
    }

    @Test
    fun testAudioQualityClassifier_cloudMatchingUidValidationAndDisplayFormatting() {
        // 1. Valid vs invalid NCM UID extraction
        val online = PlayableMedia.Online(id = "26000001", title = "T", artist = "A", album = "Al")
        assertEquals("26000001", AudioQualityClassifier.extractValidNcmSongId(online))

        val hashUri = "file:///music/unknown.flac"
        val untrustedHashLocal = PlayableMedia.LocalNcm(
            id = hashUri.hashCode().toString(),
            title = "unknown",
            artist = "",
            album = "",
            uri = hashUri,
            format = AudioFormat.FLAC,
            hasEmbeddedNcmMetadata = false
        )
        assertNull(AudioQualityClassifier.extractValidNcmSongId(untrustedHashLocal, PlaylistSourceType.LOCAL))

        val embeddedLocal = PlayableMedia.LocalNcm(
            id = "26000001",
            title = "αterlβus (2025 Remaster)",
            artist = "Aoi",
            album = "αterlβus (2025 Remaster)",
            uri = "file:///music/aterlbus.flac",
            format = AudioFormat.FLAC,
            hasEmbeddedNcmMetadata = true
        )
        assertEquals("26000001", AudioQualityClassifier.extractValidNcmSongId(embeddedLocal, PlaylistSourceType.LOCAL))

        // 2. Cloud quality matching for 24-bit / 44.1 kHz FLAC (NCM lossless tier) -> LOSSLESS, NOT HIRES
        val cloudQualities = listOf(
            AvailableSongQuality(QualityLevel.JYMASTER, bitrateBps = 6_406_000, sampleRateHz = 192000, fileSizeBytes = 97_100_000L),
            AvailableSongQuality(QualityLevel.JYEFFECT, bitrateBps = 3_607_000, sampleRateHz = 96000, fileSizeBytes = 54_600_000L),
            AvailableSongQuality(QualityLevel.LOSSLESS, bitrateBps = 1_870_000, sampleRateHz = 44100, fileSizeBytes = 28_311_552L),
            AvailableSongQuality(QualityLevel.EXHIGH, bitrateBps = 320_000, sampleRateHz = 44100, fileSizeBytes = 4_823_449L),
            AvailableSongQuality(QualityLevel.STANDARD, bitrateBps = 128_000, sampleRateHz = 44100, fileSizeBytes = 1_992_294L)
        )
        val local24_44 = AudioFormatInfo(
            bitrateKbps = 1886,
            sampleRateHz = 44100,
            bitDepthBits = 24,
            mimeType = "audio/flac",
            channels = 2,
            fileSizeBytes = 28_570_940L
        )
        val matchedLossless = AudioQualityClassifier.matchCloudQuality(local24_44, cloudQualities)
        assertEquals(AudioQualityBadge.LOSSLESS, matchedLossless)
        assertEquals("无损-44.1kHz-24bit", AudioQualityClassifier.formatDisplayLabel(matchedLossless, local24_44))

        // 3. Distinguishes JYEFFECT vs HIRES at 96 kHz by bitrate/size
        val dual96Qualities = listOf(
            AvailableSongQuality(QualityLevel.JYEFFECT, bitrateBps = 3_607_000, sampleRateHz = 96000, fileSizeBytes = 54_600_000L),
            AvailableSongQuality(QualityLevel.HIRES, bitrateBps = 2_304_000, sampleRateHz = 96000, fileSizeBytes = 35_000_000L)
        )
        val localJyeffect = AudioFormatInfo(bitrateKbps = 3590, sampleRateHz = 96000, bitDepthBits = 24, mimeType = "audio/flac", fileSizeBytes = 54_900_000L)
        val localHires = AudioFormatInfo(bitrateKbps = 2310, sampleRateHz = 96000, bitDepthBits = 24, mimeType = "audio/flac", fileSizeBytes = 35_200_000L)
        assertEquals(AudioQualityBadge.JYEFFECT, AudioQualityClassifier.matchCloudQuality(localJyeffect, dual96Qualities))
        assertEquals(AudioQualityBadge.HIRES, AudioQualityClassifier.matchCloudQuality(localHires, dual96Qualities))

        // 4. Unmatched / empty cloud list -> null badge -> "<采样率>-<位深>" only
        assertNull(AudioQualityClassifier.matchCloudQuality(local24_44, emptyList()))
        assertEquals("44.1kHz-24bit", AudioQualityClassifier.formatDisplayLabel(null, local24_44))
        assertEquals("96kHz-24bit", AudioQualityClassifier.formatDisplayLabel(null, localHires))
    }

    @Test
    fun testUserSessionManager_downloadSettingsDefaultsAndIndependence() {
        // Default values required by spec:
        // - auto download on favorite: OFF by default
        // - Wi-Fi only: ON by default
        // - separate default download quality
        assertFalse(sessionManager.isAutoDownloadOnFavoriteEnabled())
        assertTrue(sessionManager.isAutoDownloadWifiOnlyEnabled())
        assertEquals(QualityLevel.EXHIGH, sessionManager.getDownloadQualityLevel())

        // Log in as VIP user
        sessionManager.saveCookie("MUSIC_U=test_vip_cookie;")
        sessionManager.saveUserProfile(UserProfile(userId = 10L, nickname = "VipUser", vipType = 11, isSvip = false))

        // Playback quality and download quality must remain completely independent
        sessionManager.saveQualityLevel(QualityLevel.STANDARD)
        sessionManager.saveDownloadQualityLevel(QualityLevel.HIRES)
        assertEquals(QualityLevel.STANDARD, sessionManager.getEffectiveQualityLevel())
        assertEquals(QualityLevel.HIRES, sessionManager.getEffectiveDownloadQualityLevel())

        // VIP clamping applies independently to download quality
        sessionManager.saveDownloadQualityLevel(QualityLevel.JYMASTER)
        assertEquals(QualityLevel.JYEFFECT, sessionManager.getEffectiveDownloadQualityLevel())
        assertEquals(QualityLevel.STANDARD, sessionManager.getEffectiveQualityLevel())

        // Wi-Fi / Mobile Data playback quality isolation does NOT affect default download quality
        assertFalse(sessionManager.isNetworkQualityIsolationEnabled())
        sessionManager.setNetworkQualityIsolationEnabled(true)
        sessionManager.saveWifiQualityLevel(QualityLevel.HIRES)
        sessionManager.saveCellularQualityLevel(QualityLevel.STANDARD)
        assertEquals(QualityLevel.HIRES, sessionManager.getEffectiveQualityLevel(isWifi = true))
        assertEquals(QualityLevel.STANDARD, sessionManager.getEffectiveQualityLevel(isWifi = false))
        assertEquals(QualityLevel.JYEFFECT, sessionManager.getEffectiveDownloadQualityLevel())

        // Updating active playback quality on cellular updates cellular only
        sessionManager.saveActivePlaybackQualityLevel(QualityLevel.LOSSLESS, isWifi = false)
        assertEquals(QualityLevel.LOSSLESS, sessionManager.getCellularQualityLevel())
        assertEquals(QualityLevel.HIRES, sessionManager.getWifiQualityLevel())
        assertEquals(QualityLevel.JYMASTER, sessionManager.getDownloadQualityLevel())

        // Special quality fallback target preference persists and validates allowed options
        assertEquals(QualityLevel.HIRES, sessionManager.getSpecialQualityFallbackTarget())
        sessionManager.saveSpecialQualityFallbackTarget(QualityLevel.LOSSLESS)
        assertEquals(QualityLevel.LOSSLESS, sessionManager.getSpecialQualityFallbackTarget())

        // Persisting toggles works across manager instances
        sessionManager.setAutoDownloadOnFavoriteEnabled(true)
        sessionManager.setAutoDownloadWifiOnlyEnabled(false)
        assertEquals(
            "/storage/emulated/0/Download/netease/cloudmusic/Music/",
            sessionManager.getDownloadPath()
        )
        sessionManager.saveDownloadPath("/storage/emulated/0/Music/AmeCustom")
        assertEquals("/storage/emulated/0/Music/AmeCustom/", sessionManager.getDownloadPath())

        val reloaded = UserSessionManager(context)
        assertTrue(reloaded.isAutoDownloadOnFavoriteEnabled())
        assertFalse(reloaded.isAutoDownloadWifiOnlyEnabled())
        assertTrue(reloaded.isNetworkQualityIsolationEnabled())
        assertEquals(QualityLevel.HIRES, reloaded.getWifiQualityLevel())
        assertEquals(QualityLevel.LOSSLESS, reloaded.getCellularQualityLevel())
        assertEquals(QualityLevel.LOSSLESS, reloaded.getSpecialQualityFallbackTarget())
        assertEquals(QualityLevel.JYMASTER, reloaded.getDownloadQualityLevel())
        assertEquals(QualityLevel.STANDARD, reloaded.getQualityLevel())
        assertEquals("/storage/emulated/0/Music/AmeCustom/", reloaded.getDownloadPath())

        // Reset restores NetEase Cloud Music default path
        reloaded.resetDownloadPath()
        assertEquals(
            "/storage/emulated/0/Download/netease/cloudmusic/Music/",
            reloaded.getDownloadPath()
        )

        // SAF tree URI display formatting
        assertEquals(
            "/storage/emulated/0/Music/HiRes/",
            UserSessionManager.formatDownloadPathForDisplay(
                "content://com.android.externalstorage.documents/tree/primary%3AMusic%2FHiRes"
            )
        )

        // Android 10+ MediaStore relative path mapping for default NetEase path & custom Music path
        val defaultTarget = AudioDownloadManager.resolveMediaStoreTarget(UserSessionManager.DEFAULT_DOWNLOAD_PATH)
        assertNotNull(defaultTarget)
        assertEquals("Download/netease/cloudmusic/Music/", defaultTarget!!.second)

        val musicTarget = AudioDownloadManager.resolveMediaStoreTarget("/storage/emulated/0/Music/AmeCustom/")
        assertNotNull(musicTarget)
        assertEquals("Music/AmeCustom/", musicTarget!!.second)
    }

    @Test
    fun testAudioDownloadManager_manualDownloadAndAutoDownloadPolicies() = runBlocking {
        // Prepare synthetic 24-bit FLAC source file for local file:// download test
        val srcFlac = File(context.cacheDir, "mock_source_24bit.flac").apply {
            writeBytes(buildSyntheticFlacBytes(sampleRate = 96000, channels = 2, bitsPerSample = 24, totalSamples = 96000L * 180L))
        }
        val requestedQualities = CopyOnWriteArrayList<QualityLevel>()
        var isWifi = false

        sessionManager.saveCookie("MUSIC_U=test_vip_cookie;")
        sessionManager.saveUserProfile(UserProfile(userId = 20L, nickname = "VipUser", vipType = 11, isSvip = false))
        sessionManager.saveQualityLevel(QualityLevel.STANDARD) // Playback quality
        sessionManager.saveDownloadQualityLevel(QualityLevel.HIRES) // Separate default download quality

        val manager = AudioDownloadManager(
            context = context,
            ncmApi = ncmApi,
            sessionManager = sessionManager,
            playlistManager = playlistManager,
            downloadsDirOverride = downloadsDir,
            isWifiConnectedProvider = { isWifi },
            songUrlResolver = { _, q ->
                requestedQualities.add(q)
                ResolvedSongUrl(
                    url = Uri.fromFile(srcFlac).toString(),
                    bitrate = 2304,
                    sampleRate = 96000,
                    formatType = "flac",
                    level = q.value,
                    size = srcFlac.length(),
                    isFreeTrial = false
                )
            }
        )

        val song1 = PlayableMedia.Online(
            id = "10001",
            title = "Rainy Melody",
            artist = "Ame Artist",
            album = "Blue Sky",
            durationMs = 180_000L
        )

        // 1. Auto-download disabled by default -> SKIPPED_DISABLED
        assertEquals(AutoDownloadTriggerResult.SKIPPED_DISABLED, manager.maybeAutoDownloadOnFavorite(song1))
        assertTrue(requestedQualities.isEmpty())

        // 2. Enable auto-download, Wi-Fi-only still true, Wi-Fi disconnected -> SKIPPED_NOT_WIFI
        sessionManager.setAutoDownloadOnFavoriteEnabled(true)
        assertEquals(AutoDownloadTriggerResult.SKIPPED_NOT_WIFI, manager.maybeAutoDownloadOnFavorite(song1))
        assertTrue(requestedQualities.isEmpty())

        // 3. Connect Wi-Fi -> STARTED and uses DEFAULT DOWNLOAD QUALITY (HIRES), NOT playback quality (STANDARD)
        isWifi = true
        assertEquals(AutoDownloadTriggerResult.STARTED, manager.maybeAutoDownloadOnFavorite(song1))
        // Wait briefly for coroutine download to finish
        val deadline = System.currentTimeMillis() + 5_000L
        while (!manager.isDownloaded(song1.id) && System.currentTimeMillis() < deadline) {
            Thread.sleep(25)
        }
        assertTrue(manager.isDownloaded(song1.id))
        assertEquals(listOf(QualityLevel.HIRES), requestedQualities.toList())

        val record = manager.getDownloadedRecord(song1.id)
        assertNotNull(record)
        assertEquals(24, record!!.bitDepthBits)
        assertEquals(96000, record.sampleRateHz)
        assertTrue(File(record.filePath).exists())

        // Downloaded song must also be locally matchable via PlaylistManager
        val localMatch = playlistManager.findLocalMatch(song1)
        assertNotNull(localMatch)
        assertEquals(record.uri, localMatch!!.uri)

        // 4. Favoriting an already-downloaded track skips duplicate download
        assertEquals(AutoDownloadTriggerResult.SKIPPED_ALREADY_DOWNLOADED, manager.maybeAutoDownloadOnFavorite(song1))

        // 5. Disable Wi-Fi-only -> auto-download works even when Wi-Fi is off
        isWifi = false
        sessionManager.setAutoDownloadWifiOnlyEnabled(false)
        val song2 = song1.copy(id = "10002", title = "Cellular Track")
        assertEquals(AutoDownloadTriggerResult.STARTED, manager.maybeAutoDownloadOnFavorite(song2))
        val deadline2 = System.currentTimeMillis() + 5_000L
        while (!manager.isDownloaded(song2.id) && System.currentTimeMillis() < deadline2) {
            Thread.sleep(25)
        }
        assertTrue(manager.isDownloaded(song2.id))

        // 6. Manual blocking download with explicit quality (LOSSLESS) succeeds and overrides quality
        val song3 = song1.copy(id = "10003", title = "Manual Track")
        val manualRes = manager.downloadSongBlocking(song3, QualityLevel.LOSSLESS)
        assertTrue(manualRes.isSuccess)
        assertEquals("lossless", manualRes.getOrNull()?.requestedQuality)
        assertTrue(manager.isDownloaded(song3.id))

        // 7. Delete downloaded track removes file and record
        assertTrue(manager.deleteDownloadedTrack(song3.id))
        assertFalse(manager.isDownloaded(song3.id))
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun testPlayerScreen_progressBarDisplaysQualityBadgeForOnlineAndLocalTracks() {
        val onlineTrack = PlayableMedia.Online(
            id = "5001",
            title = "Online Hi-Res",
            artist = "Artist",
            album = "Album",
            durationMs = 225_000L
        )
        val controller = FakeDownloadTestPlayer(
            track = onlineTrack,
            formatInfo = AudioFormatInfo(
                bitrateKbps = 2304,
                sampleRateHz = 96000,
                bitDepthBits = 24,
                mimeType = "audio/flac",
                qualityLevel = "hires"
            )
        )

        val cloudMap = mapOf(
            "26000001" to listOf(
                AvailableSongQuality(QualityLevel.JYMASTER, bitrateBps = 6_406_000, sampleRateHz = 192000, fileSizeBytes = 97_100_000L),
                AvailableSongQuality(QualityLevel.JYEFFECT, bitrateBps = 3_607_000, sampleRateHz = 96000, fileSizeBytes = 54_600_000L),
                AvailableSongQuality(QualityLevel.LOSSLESS, bitrateBps = 1_870_000, sampleRateHz = 44100, fileSizeBytes = 28_311_552L),
                AvailableSongQuality(QualityLevel.EXHIGH, bitrateBps = 320_000, sampleRateHz = 44100, fileSizeBytes = 4_823_449L)
            )
        )

        composeTestRule.setContent {
            PlayerScreen(
                playerState = controller,
                playerController = controller,
                ncmApi = ncmApi,
                playlistManager = playlistManager,
                sessionManager = sessionManager,
                availableQualitiesProvider = { song -> cloudMap[song.id].orEmpty() },
                onBackClick = {},
                onAddToPlaylistClick = {},
                onToggleQueueClick = {}
            )
        }

        // Online Hi-Res badge between 00:45 and 03:45 -> "<档位>-<采样率>-<位深>"
        val startBounds = composeTestRule.onNodeWithText("00:45", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val endBounds = composeTestRule.onNodeWithText("03:45", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val badgeBounds = composeTestRule.onNodeWithTag("player_progress_quality_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        composeTestRule.onNodeWithText("Hi-Res-96kHz-24bit", useUnmergedTree = true).assertIsDisplayed()
        assertTrue(
            "Quality badge ($badgeBounds) should sit horizontally between start ($startBounds) and end ($endBounds)",
            badgeBounds.left >= startBounds.right && badgeBounds.right <= endBounds.left
        )

        // Local file WITHOUT valid NCM UID -> only "<采样率>-<位深>" and quality dialog MUST be blocked
        controller.playlistSourceType.value = PlaylistSourceType.LOCAL
        controller.currentMedia.value = PlayableMedia.LocalNcm(
            id = "local_16",
            title = "Local CD Flac",
            artist = "Local Artist",
            album = "Local Album",
            uri = "file:///music/cd.flac",
            format = AudioFormat.FLAC
        )
        controller.audioFormatInfo.value = AudioFormatInfo(
            bitrateKbps = 950,
            sampleRateHz = 44100,
            bitDepthBits = 16,
            mimeType = "audio/flac",
            channels = 2,
            qualityLevel = null
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("player_progress_quality_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertHasNoClickAction()
        composeTestRule.onNodeWithText("44.1kHz-16bit", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("playback_quality_dialog").assertDoesNotExist()

        // Local 24-bit 44.1kHz FLAC WITHOUT NCM UID -> "44.1kHz-24bit" (no guessed Hi-Res), dialog blocked
        controller.audioFormatInfo.value = AudioFormatInfo(
            bitrateKbps = 1886,
            sampleRateHz = 44100,
            bitDepthBits = 24,
            mimeType = "audio/flac",
            channels = 2,
            fileSizeBytes = 28_570_940L,
            qualityLevel = null
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("44.1kHz-24bit", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("player_progress_quality_badge", useUnmergedTree = true).assertHasNoClickAction()
        composeTestRule.onNodeWithTag("playback_quality_dialog").assertDoesNotExist()

        // Local 24-bit 44.1kHz FLAC WITH valid NCM UID that matches cloud qualities -> "无损-44.1kHz-24bit" & dialog allowed
        controller.currentMedia.value = PlayableMedia.LocalNcm(
            id = "26000001",
            title = "αterlβus (2025 Remaster)",
            artist = "Aoi",
            album = "αterlβus (2025 Remaster)",
            uri = "file:///music/aterlbus.flac",
            format = AudioFormat.FLAC,
            hasEmbeddedNcmMetadata = true
        )
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            composeTestRule.onAllNodesWithTag("player_progress_quality_badge", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
                runCatching {
                    composeTestRule.onNodeWithText("无损-44.1kHz-24bit", useUnmergedTree = true).assertExists()
                    true
                }.getOrDefault(false)
        }
        composeTestRule.onNodeWithText("无损-44.1kHz-24bit", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("player_progress_quality_badge").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            composeTestRule.onAllNodesWithTag("playback_quality_dialog").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("playback_quality_dialog").assertIsDisplayed()

        // Local track WITH numeric UID that fails cloud song matching (empty qualities) -> "44.1kHz-24bit" & dialog blocked
        controller.currentMedia.value = PlayableMedia.LocalNcm(
            id = "99999999",
            title = "Unmatched NCM Track",
            artist = "Unknown",
            album = "Unknown",
            uri = "file:///music/unmatched.flac",
            format = AudioFormat.FLAC,
            hasEmbeddedNcmMetadata = true
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("playback_quality_dialog").assertDoesNotExist()
        composeTestRule.onNodeWithText("44.1kHz-24bit", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("player_progress_quality_badge", useUnmergedTree = true).assertHasNoClickAction()
        composeTestRule.onNodeWithTag("playback_quality_dialog").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w400dp-h1600dp")
    fun testPlayerScreen_downloadPromptsQualityDialogBeforeDownloading() {
        sessionManager.saveCookie("MUSIC_U=test_vip_cookie;")
        sessionManager.saveUserProfile(UserProfile(userId = 30L, nickname = "VipUser", vipType = 11, isSvip = false))
        sessionManager.saveDownloadQualityLevel(QualityLevel.LOSSLESS)

        val capturedQualities = CopyOnWriteArrayList<QualityLevel>()
        val srcFile = File(context.cacheDir, "mock_dl.flac").apply {
            writeBytes(buildSyntheticFlacBytes(sampleRate = 96000, channels = 2, bitsPerSample = 24, totalSamples = 96000L * 60L))
        }
        val downloadManager = AudioDownloadManager(
            context = context,
            ncmApi = ncmApi,
            sessionManager = sessionManager,
            playlistManager = playlistManager,
            downloadsDirOverride = downloadsDir,
            songUrlResolver = { _, q ->
                capturedQualities.add(q)
                ResolvedSongUrl(
                    url = Uri.fromFile(srcFile).toString(),
                    formatType = "flac",
                    level = q.value,
                    size = srcFile.length(),
                    isFreeTrial = false
                )
            }
        )

        val onlineTrack = PlayableMedia.Online(
            id = "6001",
            title = "Prompt Quality Song",
            artist = "Ame",
            album = "Album",
            durationMs = 200_000L
        )
        val controller = FakeDownloadTestPlayer(onlineTrack)
        val queriedSongIds = CopyOnWriteArrayList<String>()

        composeTestRule.setContent {
            PlayerScreen(
                playerState = controller,
                playerController = controller,
                ncmApi = ncmApi,
                playlistManager = playlistManager,
                sessionManager = sessionManager,
                audioDownloadManager = downloadManager,
                availableQualitiesProvider = { song ->
                    queriedSongIds.add(song.id)
                    listOf(
                        AvailableSongQuality(QualityLevel.STANDARD, bitrateBps = 128_000, sampleRateHz = 44100, fileSizeBytes = 3_200_000L),
                        AvailableSongQuality(QualityLevel.EXHIGH, bitrateBps = 320_000, sampleRateHz = 44100, fileSizeBytes = 8_000_000L),
                        AvailableSongQuality(QualityLevel.LOSSLESS, bitrateBps = 950_000, sampleRateHz = 44100, fileSizeBytes = 25_000_000L),
                        AvailableSongQuality(QualityLevel.HIRES, bitrateBps = 2_304_000, sampleRateHz = 96000, fileSizeBytes = 62_000_000L)
                    )
                },
                onBackClick = {},
                onAddToPlaylistClick = {},
                onToggleQueueClick = {}
            )
        }

        // Open quick functions and click "下载音频"
        composeTestRule.onNodeWithTag("btn_quick_functions").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quick_card_download_audio").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Quality prompt dialog MUST appear and query cloud available qualities BEFORE any download starts
        composeTestRule.onNodeWithTag("download_quality_dialog").assertIsDisplayed()
        composeTestRule.waitUntil(timeoutMillis = 15_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            val found = composeTestRule.onAllNodesWithTag("download_quality_option_hires").fetchSemanticsNodes().isNotEmpty()
            if (!found) Thread.sleep(25)
            found
        }
        assertEquals(listOf(onlineTrack.id), queriedSongIds.toList())
        assertTrue(capturedQualities.isEmpty())

        // Unavailable cloud qualities (e.g. JYMASTER / DOLBY) must NOT be displayed
        composeTestRule.onNodeWithTag("download_quality_option_jymaster").assertDoesNotExist()
        composeTestRule.onNodeWithTag("download_quality_option_dolby").assertDoesNotExist()

        // Pick Hi-Res and confirm download
        composeTestRule.onNodeWithTag("download_quality_option_hires").performClick()
        composeTestRule.onNodeWithTag("btn_confirm_download_quality").performClick()
        composeTestRule.waitForIdle()

        val deadline = System.currentTimeMillis() + 5_000L
        while (!downloadManager.isDownloaded(onlineTrack.id) && System.currentTimeMillis() < deadline) {
            Thread.sleep(25)
        }
        assertTrue(downloadManager.isDownloaded(onlineTrack.id))
        assertEquals(listOf(QualityLevel.HIRES), capturedQualities.toList())
    }

    @Test
    fun testCloudAvailableQualitiesParsingAndInitialSelection() {
        val musicDetailJson = """
            {
              "code": 200,
              "data": {
                "songId": 123456,
                "l": {"br": 128000, "size": 3100000, "sr": 44100},
                "h": {"br": 320000, "size": 7800000, "sr": 44100},
                "sq": {"br": 950000, "size": 24000000, "sr": 44100},
                "hr": {"br": 2304000, "size": 61000000, "sr": 96000},
                "vi": {"br": 1920000, "size": 52000000, "sr": 48000},
                "db": null,
                "sk": {"br": 0, "size": 0, "sr": 0},
                "jm": {"br": 3800000, "size": 115000000, "sr": 192000}
              }
            }
        """.trimIndent()
        val parsed = NcmApi.parseAvailableQualitiesFromMusicDetailJson(musicDetailJson)
        // Special qualities first (VIVID), followed by normal qualities ordered high-to-low
        assertEquals(
            listOf(
                QualityLevel.VIVID,
                QualityLevel.JYMASTER,
                QualityLevel.HIRES,
                QualityLevel.LOSSLESS,
                QualityLevel.EXHIGH,
                QualityLevel.STANDARD
            ),
            parsed.map { it.quality }
        )
        assertEquals(96000, parsed.first { it.quality == QualityLevel.HIRES }.sampleRateHz)
        assertEquals(61_000_000L, parsed.first { it.quality == QualityLevel.HIRES }.fileSizeBytes)

        val songDetailJson = """
            {
              "code": 200,
              "songs": [{
                "id": 123456,
                "l": {"br": 128000, "size": 3100000, "sr": 44100},
                "h": {"br": 320000, "size": 7800000, "sr": 44100},
                "sq": null,
                "hr": null
              }]
            }
        """.trimIndent()
        val fallbackParsed = NcmApi.parseAvailableQualitiesFromSongDetailJson(songDetailJson)
        assertEquals(listOf(QualityLevel.EXHIGH, QualityLevel.STANDARD), fallbackParsed.map { it.quality })

        // VIP user prefers JYMASTER (SVIP only) -> falls back to highest unlocked available (HIRES, since JYEFFECT absent)
        assertEquals(
            QualityLevel.HIRES,
            pickInitialDownloadQuality(parsed, preferredDefault = QualityLevel.JYMASTER, userVipTier = VipTier.VIP)
        )
        // Free user (VipTier.NONE) prefers LOSSLESS (VIP) with EXHIGH & STANDARD available -> falls back to EXHIGH (highest unlocked)
        assertEquals(
            QualityLevel.EXHIGH,
            pickInitialDownloadQuality(fallbackParsed, preferredDefault = QualityLevel.LOSSLESS, userVipTier = VipTier.NONE)
        )
    }

    @Test
    fun testStatusBarContrastDetectionAndOverrideStack() {
        // Split bitmap: top half bright white, bottom half pitch black
        val topLightBmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until 64) {
                val color = if (y < 32) android.graphics.Color.WHITE else android.graphics.Color.BLACK
                for (x in 0 until 64) setPixel(x, y, color)
            }
        }
        val topAvg = extractTopStripAverageColor(topLightBmp)
        val bottomAvg = extractBottomStripAverageColor(topLightBmp)
        assertTrue(topAvg.red > 0.95f && topAvg.green > 0.95f && topAvg.blue > 0.95f)
        assertTrue(bottomAvg.red < 0.05f && bottomAvg.green < 0.05f && bottomAvg.blue < 0.05f)

        // Bright top cover with blur overlay must still be recognized as light status bar background (dark icons)
        val lightTopPalette = buildPlayerExpressivePalette(
            coverSeedColor = Color(0xFF4A90E2),
            coverAverageColor = Color(0xFF808080),
            coverTopAverageColor = topAvg,
            coverBottomAverageColor = bottomAvg,
            blurCoverBackground = true
        )
        assertTrue(
            "Bright top strip (${lightTopPalette.statusBarBackgroundColor}) must use dark status bar icons",
            lightTopPalette.isLightStatusBarBackground
        )
        assertFalse(
            "Dark bottom strip (${lightTopPalette.navigationBarBackgroundColor}) must use light nav bar icons",
            lightTopPalette.isLightNavigationBarBackground
        )

        // Reverse split: dark top + bright bottom -> status bar must stay dark background (light/white icons)
        val darkTopPalette = buildPlayerExpressivePalette(
            coverSeedColor = Color(0xFF4A90E2),
            coverAverageColor = Color(0xFF808080),
            coverTopAverageColor = Color.Black,
            coverBottomAverageColor = Color.White,
            blurCoverBackground = true
        )
        assertFalse(darkTopPalette.isLightStatusBarBackground)

        // Non-blur light/dark theme backgrounds
        val nonBlurLight = buildPlayerExpressivePalette(
            coverSeedColor = Color(0xFF6750A4),
            darkTheme = false,
            blurCoverBackground = false,
            useMaterialBackground = true
        )
        val nonBlurDark = buildPlayerExpressivePalette(
            coverSeedColor = Color(0xFF6750A4),
            darkTheme = true,
            blurCoverBackground = false,
            useMaterialBackground = true
        )
        assertTrue(nonBlurLight.isLightStatusBarBackground)
        assertFalse(nonBlurDark.isLightStatusBarBackground)
        assertTrue(shouldUseDarkSystemBarIcons(computeEffectiveStatusBarColor(Color.White, Color(0xFF202020), true)))
        assertFalse(shouldUseDarkSystemBarIcons(computeEffectiveStatusBarColor(Color(0xFF202020), Color(0xFF202020), true)))

        // SystemBarAppearanceController stack behavior
        val barController = SystemBarAppearanceController()
        assertNull(barController.activeOverrideOrNull())
        barController.setOverride("player_screen", isLightStatusBars = true, isLightNavigationBars = false)
        assertEquals(true, barController.activeOverrideOrNull()?.isLightStatusBars)
        assertEquals(false, barController.activeOverrideOrNull()?.isLightNavigationBars)
        // Updating existing key replaces in place without duplicating
        barController.setOverride("player_screen", isLightStatusBars = false, isLightNavigationBars = false)
        assertEquals(false, barController.activeOverrideOrNull()?.isLightStatusBars)
        // Clearing restores base (null)
        barController.clearOverride("player_screen")
        assertNull(barController.activeOverrideOrNull())
    }

    @Test
    @Config(qualifiers = "w400dp-h3200dp")
    fun testSettingsScreen_downloadSettingsDefaultStatesAndIndependentQualitySelection() {
        sessionManager.saveCookie("MUSIC_U=test_vip_cookie;")
        sessionManager.saveUserProfile(UserProfile(userId = 40L, nickname = "VipUser", vipType = 11, isSvip = false))
        sessionManager.saveQualityLevel(QualityLevel.STANDARD)
        val localFolderManager = LocalFolderManager(context, sessionManager, playlistManager, ncmApi)

        composeTestRule.setContent {
            SettingsScreen(
                sessionManager = sessionManager,
                ncmApi = ncmApi,
                localFolderManager = localFolderManager,
                onBack = {}
            )
        }
        composeTestRule.waitForIdle()

        // Navigate into second-level Download & Offline settings
        composeTestRule.onNodeWithTag("settings_category_download").performClick()
        composeTestRule.waitForIdle()

        // Default states: auto-download OFF, Wi-Fi-only ON
        composeTestRule.onNodeWithTag("switch_auto_download_favorite").assertIsOff()
        composeTestRule.onNodeWithTag("switch_auto_download_wifi_only").assertIsOn()

        // Toggle auto-download ON and Wi-Fi-only OFF
        composeTestRule.onNodeWithTag("switch_auto_download_favorite").performClick()
        composeTestRule.onNodeWithTag("switch_auto_download_wifi_only").performClick()
        composeTestRule.waitForIdle()
        assertTrue(sessionManager.isAutoDownloadOnFavoriteEnabled())
        assertFalse(sessionManager.isAutoDownloadWifiOnlyEnabled())

        // Select independent default download quality -> does not modify playback quality
        composeTestRule.onNodeWithTag("setting_download_quality").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("选择默认下载音质").assertIsDisplayed()
        composeTestRule.onNodeWithTag("quality_option_lossless").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertEquals(QualityLevel.LOSSLESS, sessionManager.getDownloadQualityLevel())
        assertEquals(QualityLevel.STANDARD, sessionManager.getQualityLevel())

        // Verify default download path is NetEase original path and custom path dialog opens cleanly
        composeTestRule.onNodeWithText("/storage/emulated/0/Download/netease/cloudmusic/Music/").assertIsDisplayed()
        composeTestRule.onNodeWithTag("setting_download_path").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dialog_download_path").assertIsDisplayed()
        composeTestRule.onNodeWithTag("btn_save_download_path").performClick()
        composeTestRule.waitForIdle()
        assertEquals(UserSessionManager.DEFAULT_DOWNLOAD_PATH, sessionManager.getDownloadPath())
    }

    @Test
    @Config(qualifiers = "w400dp-h1600dp")
    fun testPlayerScreen_progressQualityBadgeControl_showsDownloadedMarkerAndSwitchesQuality() = runBlocking {
        sessionManager.saveCookie("MUSIC_U=test_svip_cookie;")
        sessionManager.saveUserProfile(UserProfile(userId = 50L, nickname = "SvipUser", vipType = 11, isSvip = true))
        sessionManager.saveQualityLevel(QualityLevel.HIRES)
        sessionManager.saveDownloadQualityLevel(QualityLevel.JYMASTER)

        // Pre-download track 7001 at LOSSLESS quality so "已下载" badge must appear on LOSSLESS option
        val srcFile = File(context.cacheDir, "mock_dl_lossless.flac").apply {
            writeBytes(buildSyntheticFlacBytes(sampleRate = 44100, channels = 2, bitsPerSample = 16, totalSamples = 44100L * 60L))
        }
        val downloadManager = AudioDownloadManager(
            context = context,
            ncmApi = ncmApi,
            sessionManager = sessionManager,
            playlistManager = playlistManager,
            downloadsDirOverride = downloadsDir,
            songUrlResolver = { _, q ->
                ResolvedSongUrl(
                    url = Uri.fromFile(srcFile).toString(),
                    formatType = "flac",
                    level = q.value,
                    size = srcFile.length(),
                    isFreeTrial = false
                )
            }
        )
        val onlineTrack = PlayableMedia.Online(
            id = "7001",
            title = "Switchable Quality Song",
            artist = "Ame",
            album = "Album",
            durationMs = 200_000L
        )
        assertTrue(downloadManager.downloadSongBlocking(onlineTrack, QualityLevel.LOSSLESS).isSuccess)
        assertEquals(setOf(QualityLevel.LOSSLESS), downloadManager.getDownloadedQualityLevels(onlineTrack.id))

        val controller = FakeDownloadTestPlayer(
            track = onlineTrack,
            formatInfo = AudioFormatInfo(
                bitrateKbps = 2304,
                sampleRateHz = 96000,
                bitDepthBits = 24,
                mimeType = "audio/flac",
                qualityLevel = "hires"
            )
        )

        composeTestRule.setContent {
            PlayerScreen(
                playerState = controller,
                playerController = controller,
                ncmApi = ncmApi,
                playlistManager = playlistManager,
                sessionManager = sessionManager,
                audioDownloadManager = downloadManager,
                availableQualitiesProvider = {
                    // Intentionally pass unsorted list to confirm dialog sorts special first, normal high-to-low
                    listOf(
                        AvailableSongQuality(QualityLevel.STANDARD, bitrateBps = 128_000, sampleRateHz = 44100, fileSizeBytes = 3_200_000L),
                        AvailableSongQuality(QualityLevel.LOSSLESS, bitrateBps = 950_000, sampleRateHz = 44100, fileSizeBytes = 25_000_000L),
                        AvailableSongQuality(QualityLevel.HIRES, bitrateBps = 2_304_000, sampleRateHz = 96000, fileSizeBytes = 62_000_000L),
                        AvailableSongQuality(QualityLevel.DOLBY, bitrateBps = 768_000, sampleRateHz = 48000, fileSizeBytes = 20_000_000L)
                    )
                },
                onBackClick = {},
                onAddToPlaylistClick = {},
                onToggleQueueClick = {}
            )
        }

        // Click progress bar quality badge -> opens PlaybackQualitySelectionDialog
        composeTestRule.onNodeWithTag("player_progress_quality_badge").assertIsDisplayed().performClick()
        composeTestRule.waitUntil(timeoutMillis = 15_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            val found = composeTestRule.onAllNodesWithTag("playback_quality_option_lossless").fetchSemanticsNodes().isNotEmpty()
            if (!found) Thread.sleep(25)
            found
        }
        composeTestRule.onNodeWithTag("playback_quality_dialog").assertIsDisplayed()

        // Verify ordering: DOLBY (special) sits above HIRES (normal high), which sits above LOSSLESS
        val listBounds = composeTestRule.onNodeWithTag("song_quality_dialog_list").fetchSemanticsNode().boundsInRoot
        val dolbyBounds = composeTestRule.onNodeWithTag("playback_quality_option_dolby").fetchSemanticsNode().boundsInRoot
        val hiresBounds = composeTestRule.onNodeWithTag("playback_quality_option_hires").fetchSemanticsNode().boundsInRoot
        val losslessBounds = composeTestRule.onNodeWithTag("playback_quality_option_lossless").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Quality list should expand immediately to full height without slow dialog resize crawl (height=${listBounds.height})",
            listBounds.height > 200f
        )
        assertTrue("Special quality DOLBY should sit above normal HIRES", dolbyBounds.top < hiresBounds.top)
        assertTrue("Higher normal quality HIRES should sit above LOSSLESS", hiresBounds.top < losslessBounds.top)

        // Verify "当前" marker on HIRES and "已下载" extra marker on LOSSLESS
        composeTestRule.onNodeWithTag("playback_quality_current_badge_hires", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("playback_quality_downloaded_badge_lossless", useUnmergedTree = true).assertIsDisplayed()

        // Switch to LOSSLESS -> calls switchCurrentTrackQuality, updates default playback quality, leaves download quality untouched
        composeTestRule.onNodeWithTag("playback_quality_option_lossless").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("btn_confirm_playback_quality").performClick()
        composeTestRule.waitForIdle()

        assertEquals(listOf(QualityLevel.LOSSLESS), controller.switchedQualities.toList())
        assertEquals(QualityLevel.LOSSLESS, sessionManager.getQualityLevel())
        assertEquals(QualityLevel.JYMASTER, sessionManager.getDownloadQualityLevel())
    }

    @Test
    @Config(qualifiers = "w400dp-h1600dp")
    fun testDownloadQualityDialog_marksAlreadyDownloadedQuality() = runBlocking {
        sessionManager.saveCookie("MUSIC_U=test_vip_cookie;")
        sessionManager.saveUserProfile(UserProfile(userId = 51L, nickname = "VipUser", vipType = 11, isSvip = false))

        val srcFile = File(context.cacheDir, "mock_dl_hires_badge.flac").apply {
            writeBytes(buildSyntheticFlacBytes(sampleRate = 96000, channels = 2, bitsPerSample = 24, totalSamples = 96000L * 60L))
        }
        val downloadManager = AudioDownloadManager(
            context = context,
            ncmApi = ncmApi,
            sessionManager = sessionManager,
            playlistManager = playlistManager,
            downloadsDirOverride = downloadsDir,
            songUrlResolver = { _, q ->
                ResolvedSongUrl(
                    url = Uri.fromFile(srcFile).toString(),
                    formatType = "flac",
                    level = q.value,
                    size = srcFile.length(),
                    isFreeTrial = false
                )
            }
        )
        val onlineTrack = PlayableMedia.Online(
            id = "7002",
            title = "Downloaded Badge Track",
            artist = "Ame",
            album = "Album",
            durationMs = 200_000L
        )
        assertTrue(downloadManager.downloadSongBlocking(onlineTrack, QualityLevel.HIRES).isSuccess)
        val controller = FakeDownloadTestPlayer(onlineTrack)

        composeTestRule.setContent {
            PlayerScreen(
                playerState = controller,
                playerController = controller,
                ncmApi = ncmApi,
                playlistManager = playlistManager,
                sessionManager = sessionManager,
                audioDownloadManager = downloadManager,
                availableQualitiesProvider = {
                    listOf(
                        AvailableSongQuality(QualityLevel.HIRES, bitrateBps = 2_304_000, sampleRateHz = 96000, fileSizeBytes = 62_000_000L),
                        AvailableSongQuality(QualityLevel.LOSSLESS, bitrateBps = 950_000, sampleRateHz = 44100, fileSizeBytes = 25_000_000L)
                    )
                },
                onBackClick = {},
                onAddToPlaylistClick = {},
                onToggleQueueClick = {}
            )
        }

        composeTestRule.onNodeWithTag("btn_quick_functions").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quick_card_download_audio").performScrollTo().performClick()
        composeTestRule.waitUntil(timeoutMillis = 15_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            val found = composeTestRule.onAllNodesWithTag("download_quality_option_hires").fetchSemanticsNodes().isNotEmpty()
            if (!found) Thread.sleep(25)
            found
        }
        composeTestRule.onNodeWithTag("download_quality_downloaded_badge_hires", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("download_quality_downloaded_badge_lossless", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w400dp-h3200dp")
    fun testSettingsScreen_networkQualityIsolationAndSpecialFallbackSettings() {
        sessionManager.saveCookie("MUSIC_U=test_svip_cookie;")
        sessionManager.saveUserProfile(UserProfile(userId = 60L, nickname = "SvipUser", vipType = 11, isSvip = true))
        sessionManager.saveDownloadQualityLevel(QualityLevel.JYMASTER)
        val localFolderManager = LocalFolderManager(context, sessionManager, playlistManager, ncmApi)

        composeTestRule.setContent {
            SettingsScreen(
                sessionManager = sessionManager,
                ncmApi = ncmApi,
                localFolderManager = localFolderManager,
                onBack = {}
            )
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("settings_category_playback").performClick()
        composeTestRule.waitForIdle()

        // Network isolation OFF initially -> unified playback quality item shown
        composeTestRule.onNodeWithTag("switch_network_quality_isolation").assertIsOff()
        composeTestRule.onNodeWithTag("setting_playback_quality").assertIsDisplayed()

        // Enable Wi-Fi / Mobile Data isolation -> separate Wi-Fi & Cellular items shown
        composeTestRule.onNodeWithTag("switch_network_quality_isolation").performClick()
        composeTestRule.waitForIdle()
        assertTrue(sessionManager.isNetworkQualityIsolationEnabled())
        composeTestRule.onNodeWithTag("setting_wifi_playback_quality").assertIsDisplayed()
        composeTestRule.onNodeWithTag("setting_cellular_playback_quality").assertIsDisplayed()

        // Pick Wi-Fi = HIRES
        composeTestRule.onNodeWithTag("setting_wifi_playback_quality").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quality_option_hires").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(QualityLevel.HIRES, sessionManager.getWifiQualityLevel())

        // Pick Cellular = STANDARD
        composeTestRule.onNodeWithTag("setting_cellular_playback_quality").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quality_option_standard").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(QualityLevel.STANDARD, sessionManager.getCellularQualityLevel())

        // Default download quality MUST remain completely unaffected
        assertEquals(QualityLevel.JYMASTER, sessionManager.getDownloadQualityLevel())

        // Configure Special Quality Fallback Target -> choose LOSSLESS
        composeTestRule.onNodeWithTag("setting_special_quality_fallback").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("special_quality_fallback_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("special_fallback_option_lossless").performClick()
        composeTestRule.waitForIdle()
        assertEquals(QualityLevel.LOSSLESS, sessionManager.getSpecialQualityFallbackTarget())
    }

    @Test
    fun testPlayerBackgroundLayer_blurCoverToggleTransitionsOver500ms() {
        val blurEnabled = mutableStateOf(true)
        val palette = buildPlayerExpressivePalette(
            coverSeedColor = Color(0xFF4A90E2),
            blurCoverBackground = true
        )

        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            PlayerBackgroundLayer(
                coverUrl = "https://example.com/cover.jpg",
                blurCoverBg = blurEnabled.value,
                palette = palette
            )
        }
        composeTestRule.mainClock.advanceTimeByFrame()
        composeTestRule.onNodeWithTag("player_blur_cover_overlay").assertExists()

        // Toggle blurCoverBg OFF -> mid-way at 250ms (< 500ms) overlay must still be fading out
        blurEnabled.value = false
        composeTestRule.mainClock.advanceTimeBy(250L)
        composeTestRule.onNodeWithTag("player_blur_cover_overlay").assertExists()

        // After completing the full 500ms transition, overlay fades out cleanly
        composeTestRule.mainClock.advanceTimeBy(PLAYER_BLUR_BG_TRANSITION_MS.toLong())
        composeTestRule.onNodeWithTag("player_blur_cover_overlay").assertDoesNotExist()
    }

    @Test
    fun testThemePrefs_loudnessOffsetModesClampingAndDbCalculation() {
        ThemePrefs.targetLoudnessLufs = -14.0f
        ThemePrefs.loudnessOffsetMode = LoudnessOffsetMode.VOLUME_PERCENT
        assertEquals(100, ThemePrefs.loudnessOffsetPercent)
        assertEquals(0.0f, ThemePrefs.computeLoudnessOffsetDb(), 0.0001f)
        assertEquals(-14.0f, ThemePrefs.effectiveTargetLoudnessLufs, 0.0001f)

        // Volume percent: 80%..125% (46 discrete integer levels)
        ThemePrefs.loudnessOffsetPercent = 50
        assertEquals(80, ThemePrefs.loudnessOffsetPercent)
        assertEquals(-1.9382f, ThemePrefs.computeLoudnessOffsetDb(), 0.001f)

        ThemePrefs.loudnessOffsetPercent = 150
        assertEquals(125, ThemePrefs.loudnessOffsetPercent)
        assertEquals(1.9382f, ThemePrefs.computeLoudnessOffsetDb(), 0.001f)

        // Target dB: -2.5 dB..+2.5 dB in 0.1 dB increments (-25..25, 51 discrete levels)
        ThemePrefs.loudnessOffsetMode = LoudnessOffsetMode.TARGET_DB
        assertEquals(0, ThemePrefs.loudnessOffsetTenthsDb)
        assertEquals(0.0f, ThemePrefs.computeLoudnessOffsetDb(), 0.0001f)

        ThemePrefs.loudnessOffsetTenthsDb = -40
        assertEquals(-25, ThemePrefs.loudnessOffsetTenthsDb)
        assertEquals(-2.5f, ThemePrefs.computeLoudnessOffsetDb(), 0.0001f)
        assertEquals(-16.5f, ThemePrefs.effectiveTargetLoudnessLufs, 0.0001f)

        ThemePrefs.loudnessOffsetTenthsDb = 40
        assertEquals(25, ThemePrefs.loudnessOffsetTenthsDb)
        assertEquals(2.5f, ThemePrefs.computeLoudnessOffsetDb(), 0.0001f)
        assertEquals(-11.5f, ThemePrefs.effectiveTargetLoudnessLufs, 0.0001f)

        // Verify persistence across ThemePrefs.init reload
        ThemePrefs.loudnessOffsetTenthsDb = 7
        ThemePrefs.init(context)
        assertEquals(LoudnessOffsetMode.TARGET_DB, ThemePrefs.loudnessOffsetMode)
        assertEquals(7, ThemePrefs.loudnessOffsetTenthsDb)
        assertEquals(-13.3f, ThemePrefs.effectiveTargetLoudnessLufs, 0.001f)
    }

    // ── Synthetic binary audio header builders ──

    private fun buildSyntheticFlacBytes(
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
        totalSamples: Long
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.US_ASCII))
        // Last metadata block (0x80) | type 0 (STREAMINFO), length = 34
        out.write(byteArrayOf(0x80.toByte(), 0x00, 0x00, 0x22))
        val info = ByteArray(34)
        // Min/max block size (4096)
        info[0] = 0x10; info[1] = 0x00
        info[2] = 0x10; info[3] = 0x00
        // Sample rate (20 bits), channels-1 (3 bits), bps-1 (5 bits), totalSamples (36 bits)
        val chMinus1 = (channels - 1) and 0x07
        val bpsMinus1 = (bitsPerSample - 1) and 0x1F
        info[10] = ((sampleRate ushr 12) and 0xFF).toByte()
        info[11] = ((sampleRate ushr 4) and 0xFF).toByte()
        info[12] = (((sampleRate and 0x0F) shl 4) or (chMinus1 shl 1) or ((bpsMinus1 ushr 4) and 0x01)).toByte()
        info[13] = (((bpsMinus1 and 0x0F) shl 4) or (((totalSamples ushr 32) and 0x0FL).toInt())).toByte()
        info[14] = ((totalSamples ushr 24) and 0xFFL).toByte()
        info[15] = ((totalSamples ushr 16) and 0xFFL).toByte()
        info[16] = ((totalSamples ushr 8) and 0xFFL).toByte()
        info[17] = (totalSamples and 0xFFL).toByte()
        out.write(info)
        // Dummy audio payload
        out.write(ByteArray(64) { 0x55 })
        return out.toByteArray()
    }

    private fun buildSyntheticWavBytes(
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        out.write(int32LE(36 + 64))
        out.write("WAVE".toByteArray(Charsets.US_ASCII))
        out.write("fmt ".toByteArray(Charsets.US_ASCII))
        out.write(int32LE(16))
        out.write(int16LE(1)) // PCM
        out.write(int16LE(channels))
        out.write(int32LE(sampleRate))
        out.write(int32LE(byteRate))
        out.write(int16LE(blockAlign))
        out.write(int16LE(bitsPerSample))
        out.write("data".toByteArray(Charsets.US_ASCII))
        out.write(int32LE(64))
        out.write(ByteArray(64))
        return out.toByteArray()
    }

    private fun buildSyntheticMp3Bytes(bitrateIndex: Int): ByteArray {
        // ID3v2.3 empty header (10 bytes, size = 0) + MPEG-1 Layer III 44.1kHz stereo frame header
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0, 0, 0, 0, 0))
        // 0xFF, 0xFB (sync + MPEG1 + Layer III + no CRC), (bitrateIndex << 4) | 0x00 (44.1kHz), 0x00 (Stereo)
        out.write(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), ((bitrateIndex and 0x0F) shl 4).toByte(), 0x00))
        out.write(ByteArray(128))
        return out.toByteArray()
    }

    private fun int16LE(v: Int): ByteArray = byteArrayOf((v and 0xFF).toByte(), ((v ushr 8) and 0xFF).toByte())

    private fun int32LE(v: Int): ByteArray = byteArrayOf(
        (v and 0xFF).toByte(),
        ((v ushr 8) and 0xFF).toByte(),
        ((v ushr 16) and 0xFF).toByte(),
        ((v ushr 24) and 0xFF).toByte()
    )
}
