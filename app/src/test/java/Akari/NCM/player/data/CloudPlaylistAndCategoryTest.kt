package Akari.NCM.player.data

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AudioFormat
import Akari.NCM.player.core.NcmUserPlaylist
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.player.AmePlayerEngine
import Akari.NCM.player.ui.component.AddSongsToPlaylistDialog
import Akari.NCM.player.ui.screen.HomepageCache
import Akari.NCM.player.ui.screen.MainScreen
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
class CloudPlaylistAndCategoryTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var playlistManager: PlaylistManager
    private lateinit var sessionManager: UserSessionManager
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
    fun playlistCategories_separateCreatedSubscribedAlbumsAndAmeLocalLibraries() {
        val created = playlistManager.createCloudPlaylistRecord(
            NcmUserPlaylist(id = 1001L, name = "我的云端歌单", subscribed = false)
        )
        val subscribed = playlistManager.saveOrUpdateSyncedPlaylist(
            ncmPlaylistId = 2002L,
            name = "收藏的他人歌单",
            coverImgUrl = null,
            songs = emptyList(),
            category = PlaylistCategory.SUBSCRIBED_PLAYLIST
        )
        val album = playlistManager.saveOrUpdateSyncedAlbum(
            ncmAlbumId = 3003L,
            name = "收藏的专辑",
            coverImgUrl = null,
            songs = emptyList()
        )
        val localFolder = playlistManager.saveOrUpdateSyncedPlaylist(
            ncmPlaylistId = PlaylistManager.LOCAL_FOLDER_PLAYLIST_ID,
            name = "本地扫描文件夹",
            coverImgUrl = null,
            songs = emptyList()
        )
        val downloaded = playlistManager.saveOrUpdateSyncedPlaylist(
            ncmPlaylistId = PlaylistManager.DOWNLOADED_PLAYLIST_ID,
            name = "已下载音乐",
            coverImgUrl = null,
            songs = emptyList()
        )
        val localCustom = playlistManager.createPlaylist("Ame 本地自建")

        assertEquals(PlaylistCategory.CREATED, created.resolvedCategory)
        assertEquals(PlaylistCategory.SUBSCRIBED_PLAYLIST, subscribed.resolvedCategory)
        assertEquals(PlaylistCategory.SUBSCRIBED_ALBUM, album.resolvedCategory)
        assertTrue(album.isCloudAlbum)
        assertFalse(album.isCloudPlaylist)
        assertEquals(PlaylistCategory.AME, localFolder.resolvedCategory)
        assertEquals(PlaylistCategory.AME, downloaded.resolvedCategory)
        assertEquals(PlaylistCategory.AME, localCustom.resolvedCategory)
    }

    @Test
    fun movingSongs_preservesCloudSongId_andRejectsUnmatchedLocalSongsForCloudPlaylist() {
        val cloudTrack = PlayableMedia.Online(
            id = "2670944688",
            title = "Unsinkable Memory",
            artist = "打打だいず",
            album = "Test Album",
            coverUrl = "https://example.com/cover.jpg",
            durationMs = 164_000L
        )
        playlistManager.saveOrUpdateSyncedPlaylist(
            ncmPlaylistId = 1001L,
            name = "来源云端歌单",
            coverImgUrl = null,
            songs = listOf(cloudTrack),
            category = PlaylistCategory.CREATED
        )

        // Local file that matches the cloud track by title/artist
        val matchedLocalFile = PlayableMedia.LocalNcm(
            id = "file:///music/unsinkable.flac".hashCode().toString(),
            title = "Unsinkable Memory",
            artist = "打打だいず",
            album = "",
            uri = "file:///music/unsinkable.flac",
            format = AudioFormat.FLAC,
            isNcm = false,
            hasEmbeddedNcmMetadata = false
        )
        // Truly unmatched local file
        val unmatchedLocalFile = PlayableMedia.LocalNcm(
            id = "file:///music/unknown_demo.mp3".hashCode().toString(),
            title = "Totally Unknown Local Demo",
            artist = "Unknown Artist",
            album = "",
            uri = "file:///music/unknown_demo.mp3",
            format = AudioFormat.MP3,
            isNcm = false,
            hasEmbeddedNcmMetadata = false
        )

        val targetLocalPlaylist = playlistManager.createPlaylist("新本地歌单")
        val targetCloudPlaylist = playlistManager.createCloudPlaylistRecord(
            NcmUserPlaylist(id = 1002L, name = "目标云端歌单", subscribed = false)
        )

        // 1. Moving matched local song into a new playlist preserves its resolved cloud ID
        val addedLocal = playlistManager.addSongsToPlaylist(targetLocalPlaylist.id, listOf(matchedLocalFile))
        assertEquals(1, addedLocal)
        val savedSong = playlistManager.playlists.value.first { it.id == targetLocalPlaylist.id }.songs.first()
        assertEquals("2670944688", savedSong.id)
        assertEquals(2670944688L, savedSong.cloudSongId)

        // 2. Moving multi-select containing an unmatched local song into a cloud playlist is rejected
        val rejectedCount = playlistManager.addSongsToPlaylist(
            targetCloudPlaylist.id,
            listOf(cloudTrack, unmatchedLocalFile)
        )
        assertEquals(0, rejectedCount)
        assertTrue(
            playlistManager.playlists.value.first { it.id == targetCloudPlaylist.id }.songs.isEmpty()
        )

        // 3. Moving matched local song + online song into a cloud playlist succeeds and keeps cloud ID
        val acceptedCount = playlistManager.addSongsToPlaylist(
            targetCloudPlaylist.id,
            listOf(matchedLocalFile)
        )
        assertEquals(1, acceptedCount)
        val savedInCloud = playlistManager.playlists.value.first { it.id == targetCloudPlaylist.id }.songs.first()
        assertEquals("2670944688", savedInCloud.id)
        assertEquals(2670944688L, savedInCloud.cloudSongId)
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun addSongsDialog_clickingCloudPlaylistWithUnmatchedLocalSong_showsRejectDialog() {
        val cloudPlaylist = playlistManager.createCloudPlaylistRecord(
            NcmUserPlaylist(id = 5001L, name = "我的云端歌单", subscribed = false)
        )
        val unmatchedLocal = PlayableMedia.LocalNcm(
            id = "file:///music/local_only.mp3".hashCode().toString(),
            title = "未匹配本地曲目",
            artist = "本地作者",
            album = "",
            uri = "file:///music/local_only.mp3",
            format = AudioFormat.MP3,
            isNcm = false,
            hasEmbeddedNcmMetadata = false
        )

        var addedCalled = false
        composeTestRule.setContent {
            AddSongsToPlaylistDialog(
                songs = listOf(unmatchedLocal),
                playlistManager = playlistManager,
                ncmApi = ncmApi,
                onDismiss = {},
                onAdded = { _, _ -> addedCalled = true }
            )
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("add_to_playlist_item_${cloudPlaylist.id}").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("cloud_playlist_reject_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("无法移入云端歌单").assertIsDisplayed()
        assertFalse("Move must be rejected for unmatched local songs", addedCalled)
        assertTrue(playlistManager.playlists.value.first { it.id == cloudPlaylist.id }.songs.isEmpty())
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun mainScreen_displaysFourCategoryTabsAndFiltersPlaylists() {
        val engine = AmePlayerEngine(context, ncmApi, usbAudioManager, sessionManager)
        playerEngine = engine

        playlistManager.createCloudPlaylistRecord(
            NcmUserPlaylist(id = 101L, name = "云端自建歌单A", subscribed = false)
        )
        playlistManager.saveOrUpdateSyncedPlaylist(
            ncmPlaylistId = 202L,
            name = "收藏歌单B",
            coverImgUrl = null,
            songs = emptyList(),
            category = PlaylistCategory.SUBSCRIBED_PLAYLIST
        )
        playlistManager.saveOrUpdateSyncedAlbum(
            ncmAlbumId = 303L,
            name = "收藏专辑C",
            coverImgUrl = null,
            songs = emptyList()
        )
        playlistManager.saveOrUpdateSyncedPlaylist(
            ncmPlaylistId = PlaylistManager.LOCAL_FOLDER_PLAYLIST_ID,
            name = "本地扫描文件夹",
            coverImgUrl = null,
            songs = emptyList()
        )
        playlistManager.saveOrUpdateSyncedPlaylist(
            ncmPlaylistId = PlaylistManager.DOWNLOADED_PLAYLIST_ID,
            name = "已下载音乐",
            coverImgUrl = null,
            songs = emptyList()
        )

        composeTestRule.setContent {
            MainScreen(playerEngine = engine)
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithContentDescription("我的").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("playlist_category_switch_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("playlist_category_tab_CREATED").assertIsDisplayed()
        composeTestRule.onNodeWithTag("playlist_category_tab_SUBSCRIBED_PLAYLIST").assertIsDisplayed()
        composeTestRule.onNodeWithTag("playlist_category_tab_SUBSCRIBED_ALBUM").assertIsDisplayed()
        composeTestRule.onNodeWithTag("playlist_category_tab_AME").assertIsDisplayed()

        // Default shows 创建 when created cloud playlists exist
        composeTestRule.onNodeWithText("云端自建歌单A").assertIsDisplayed()
        composeTestRule.onNodeWithText("本地扫描文件夹").assertDoesNotExist()

        // Switch to Ame -> local folder & downloaded are separated here
        composeTestRule.onNodeWithTag("playlist_category_tab_AME").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("本地扫描文件夹").assertIsDisplayed()
        composeTestRule.onNodeWithText("已下载音乐").assertIsDisplayed()
        composeTestRule.onNodeWithText("云端自建歌单A").assertDoesNotExist()

        // Switch to 歌单
        composeTestRule.onNodeWithTag("playlist_category_tab_SUBSCRIBED_PLAYLIST").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("收藏歌单B").assertIsDisplayed()

        // Switch to 专辑
        composeTestRule.onNodeWithTag("playlist_category_tab_SUBSCRIBED_ALBUM").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("收藏专辑C").assertIsDisplayed()
    }
}
