package Akari.NCM.player.data

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.AudioFormat
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.QualityLevel
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalScanAndAutoDownloadGuardTest {

    private lateinit var context: Context
    private lateinit var sessionManager: UserSessionManager
    private lateinit var playlistManager: PlaylistManager
    private lateinit var ncmApi: NcmApi

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("ame_playlists", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("ame_user_session", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("ame_audio_downloads", Context.MODE_PRIVATE).edit().clear().commit()
        AppLogger.init(context)
        sessionManager = UserSessionManager(context)
        playlistManager = PlaylistManager(context)
        ncmApi = NcmApi(sessionManager)
    }

    @Test
    fun playlistManager_matchesFailedNcmByFilenameFallback() {
        val fakeUri = "content://com.android.externalstorage.documents/tree/primary%3ADownload%2Fnetease%2Fcloudmusic%2FMusic/document/primary%3ADownload%2Fnetease%2Fcloudmusic%2FMusic%2FRoselia%20-%20FIRE%20BIRD.ncm"
        val failedNcm = PlayableMedia.LocalNcm(
            id = fakeUri.hashCode().toString(),
            title = "Roselia - FIRE BIRD",
            artist = "Unknown",
            album = "Unknown",
            uri = fakeUri,
            format = AudioFormat.MP3,
            isNcm = true
        )
        playlistManager.saveOrUpdateSyncedPlaylist(
            ncmPlaylistId = PlaylistManager.LOCAL_FOLDER_PLAYLIST_ID,
            name = "本地扫描文件夹",
            coverImgUrl = null,
            songs = listOf(failedNcm)
        )

        val online = PlayableMedia.Online(
            id = "1379837426",
            title = "FIRE BIRD",
            artist = "Roselia",
            album = "FIRE BIRD",
            durationMs = 324_000L
        )
        val matched = playlistManager.findLocalMatchRaw(online)
        assertNotNull("Failed NCM should still match via filename split fallback", matched)
        assertEquals(fakeUri, matched?.uri)
    }

    @Test
    fun localFolderManager_formatsSafAndFilePathsAndMergesIssues() {
        val safTree = "content://com.android.externalstorage.documents/tree/primary%3ADownload%2Fnetease%2Fcloudmusic%2FMusic"
        assertEquals(
            "Download/netease/cloudmusic/Music",
            LocalFolderManager.formatFolderDisplayName(safTree)
        )

        val safDoc = "$safTree/document/primary%3ADownload%2Fnetease%2Fcloudmusic%2FMusic%2FRoselia%20-%20FIRE%20BIRD.ncm"
        val (folder, file) = LocalFolderManager.extractFolderAndFileName(safDoc, "fallback")
        assertEquals("Download/netease/cloudmusic/Music", folder)
        assertEquals("Roselia - FIRE BIRD.ncm", file)

        val merged = LocalFolderManager.mergeFolderIssues(
            listOf(LocalScanFolderIssue(safTree, "Download/netease/cloudmusic/Music", listOf("a.ncm", "b.ncm"))),
            listOf(LocalScanFolderIssue(safTree, "Download/netease/cloudmusic/Music", listOf("b.ncm", "c.ncm")))
        )
        assertEquals(1, merged.size)
        assertEquals(listOf("a.ncm", "b.ncm", "c.ncm"), merged[0].failedFileNames)
    }

    @Test
    fun autoDownloadPlaylist_blocksWhenScanHasIssues_andReportsUnmatchedPreviouslyLocalTracks() {
        sessionManager.setAutoDownloadOnFavoriteEnabled(true)
        sessionManager.setAutoDownloadWifiOnlyEnabled(true)

        val downloadDir = File(context.cacheDir, "test_dl_guard_${System.currentTimeMillis()}").apply { mkdirs() }
        val manager = AudioDownloadManager(
            context = context,
            ncmApi = ncmApi,
            sessionManager = sessionManager,
            playlistManager = playlistManager,
            downloadsDirOverride = downloadDir,
            isWifiConnectedProvider = { true }
        )

        val previouslyMatchedTrack = PlayableMedia.LocalNcm(
            id = "1379837426",
            title = "FIRE BIRD",
            artist = "Roselia",
            album = "FIRE BIRD",
            uri = "content://com.android.externalstorage.documents/tree/primary%3ADownload%2Fnetease%2Fcloudmusic%2FMusic/document/primary%3ADownload%2Fnetease%2Fcloudmusic%2FMusic%2FRoselia%20-%20FIRE%20BIRD.ncm",
            format = AudioFormat.FLAC,
            isNcm = true
        )
        val favPlaylist = playlistManager.saveOrUpdateSyncedPlaylist(
            ncmPlaylistId = 123456L,
            name = "Akiyama-25喜欢的音乐",
            coverImgUrl = null,
            songs = listOf(previouslyMatchedTrack)
        )

        // 1. When local scan reported issues, auto-download must be skipped completely
        val blockedByScan = manager.autoDownloadPlaylist(
            playlist = favPlaylist,
            forceManual = false,
            hasLocalScanIssues = true
        )
        assertTrue(blockedByScan.skippedScanIssues)
        assertEquals(0, blockedByScan.enqueuedCount)

        // 2. Even without scan flag, a previously local-matched track that fails findLocalMatchRaw
        // must NOT be auto-downloaded and must be reported in unmatchedLocalIssues
        val mismatchRes = manager.autoDownloadPlaylist(
            playlist = favPlaylist,
            forceManual = false,
            hasLocalScanIssues = false
        )
        assertEquals(0, mismatchRes.enqueuedCount)
        assertEquals(1, mismatchRes.skippedMismatchCount)
        assertEquals(1, mismatchRes.unmatchedLocalIssues.size)
        assertEquals("Download/netease/cloudmusic/Music", mismatchRes.unmatchedLocalIssues[0].folderDisplayName)
        assertEquals(listOf("Roselia - FIRE BIRD.ncm"), mismatchRes.unmatchedLocalIssues[0].failedFileNames)
    }

    @Test
    fun downloadSongBlocking_abortsAutoDownloadWhenWifiDropsMidQueue() = runBlocking {
        sessionManager.setAutoDownloadWifiOnlyEnabled(true)
        var wifiConnected = false
        val downloadDir = File(context.cacheDir, "test_dl_wifi_${System.currentTimeMillis()}").apply { mkdirs() }
        val manager = AudioDownloadManager(
            context = context,
            ncmApi = ncmApi,
            sessionManager = sessionManager,
            playlistManager = playlistManager,
            downloadsDirOverride = downloadDir,
            isWifiConnectedProvider = { wifiConnected }
        )

        val online = PlayableMedia.Online(
            id = "999999",
            title = "Wifi Test Song",
            artist = "Test Artist",
            album = "Test Album"
        )
        val result = manager.downloadSongBlocking(
            song = online,
            targetQuality = QualityLevel.HIRES,
            isAutoDownload = true
        )
        assertFalse("Auto-download must abort when Wi-Fi is disconnected", result.isSuccess)
    }
}
