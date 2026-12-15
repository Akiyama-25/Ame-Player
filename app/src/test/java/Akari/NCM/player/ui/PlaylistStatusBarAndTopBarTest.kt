package Akari.NCM.player.ui

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AudioFormat
import Akari.NCM.player.core.HomepageBlock
import Akari.NCM.player.core.HomepageDragonBall
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.data.PlaylistManager
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.data.UsbAudioManager
import Akari.NCM.player.data.UserSessionManager
import Akari.NCM.player.player.AmePlayerEngine
import Akari.NCM.player.ui.screen.HomepageCache
import Akari.NCM.player.ui.screen.MainScreen
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import org.junit.After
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
class PlaylistStatusBarAndTopBarTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var sessionManager: UserSessionManager
    private lateinit var playlistManager: PlaylistManager
    private lateinit var ncmApi: NcmApi
    private lateinit var usbAudioManager: UsbAudioManager
    private lateinit var playerEngine: AmePlayerEngine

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
        playerEngine = AmePlayerEngine(context, ncmApi, usbAudioManager, sessionManager)
        HomepageCache.clear()
    }

    @After
    fun tearDown() {
        playerEngine.release()
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    fun testOnlinePlaylistDetail_hidesTopSearchAndSettings_andExtendsToTopEdge() {
        HomepageCache.lastLoginState = false
        HomepageCache.dragonBalls = listOf(
            HomepageDragonBall(id = -1L, name = "每日推荐")
        )
        HomepageCache.blocks = listOf(
            HomepageBlock(
                blockCode = "HOMEPAGE_BLOCK_PLAYLIST_RCMD",
                title = "推荐歌单",
                creatives = listOf(
                    HomepageBlock.Creative(
                        creativeType = "scroll_playlist",
                        title = "沉浸状态栏歌单",
                        imageUrl = "",
                        resourceId = "123456",
                        resourceType = "list",
                        action = "go_to_playlist"
                    )
                )
            )
        )

        composeTestRule.setContent {
            MainScreen(playerEngine = playerEngine)
        }
        composeTestRule.waitForIdle()

        // Homepage root shows global Search & Settings buttons in TopAppBar
        composeTestRule.onNodeWithContentDescription("搜索").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("设置").assertIsDisplayed()

        // Enter online playlist detail
        composeTestRule.onNodeWithText("沉浸状态栏歌单").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("歌单详情").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("搜索").assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("设置").assertDoesNotExist()

        val detailBounds = composeTestRule.onNodeWithTag("online_playlist_detail_root").getUnclippedBoundsInRoot()
        assertTrue(
            "Online playlist detail should extend to the top edge (status bar), actual top=${detailBounds.top}",
            detailBounds.top <= 1.dp
        )

        // Return to Homepage -> Search & Settings buttons are restored
        composeTestRule.onNodeWithContentDescription("返回").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithContentDescription("搜索").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("设置").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    fun testLocalPlaylistDetail_hidesTopSearchAndSettings_andExtendsToTopEdge() {
        val sampleSong = PlayableMedia.LocalNcm(
            id = "8001",
            title = "Immersive Track",
            artist = "Test Artist",
            album = "Test Album",
            uri = "file:///storage/emulated/0/Music/Immersive.flac",
            format = AudioFormat.FLAC,
            isNcm = false
        )
        playlistManager.saveOrUpdateSyncedPlaylist(
            ncmPlaylistId = 6666L,
            name = "本地沉浸歌单",
            coverImgUrl = null,
            songs = listOf(sampleSong)
        )

        composeTestRule.setContent {
            MainScreen(playerEngine = playerEngine)
        }
        composeTestRule.waitForIdle()

        // Switch to My tab
        composeTestRule.onNodeWithContentDescription("我的").performClick()
        composeTestRule.waitForIdle()

        // My page root shows global Search & Settings buttons, without redundant top-bar profile edit button
        composeTestRule.onNodeWithContentDescription("搜索").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("设置").assertIsDisplayed()
        composeTestRule.onNodeWithTag("btn_my_edit_profile").assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("个人资料").assertDoesNotExist()
        // Playlist manage button is icon-only (no "管理" text label)
        composeTestRule.onNodeWithTag("btn_my_manage_playlists").assertIsDisplayed()
        composeTestRule.onNodeWithText("管理").assertDoesNotExist()

        // Enter local/synced playlist detail
        composeTestRule.onNodeWithText("本地沉浸歌单").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Immersive Track").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("歌单内搜索").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("搜索").assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("设置").assertDoesNotExist()

        val detailBounds = composeTestRule.onNodeWithTag("local_playlist_detail_root").getUnclippedBoundsInRoot()
        assertTrue(
            "Local playlist detail should extend to the top edge (status bar), actual top=${detailBounds.top}",
            detailBounds.top <= 1.dp
        )

        // Return to My page -> Search & Settings buttons are restored
        composeTestRule.onNodeWithContentDescription("返回").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithContentDescription("搜索").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("设置").assertIsDisplayed()
    }
}
