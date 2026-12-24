package Akari.NCM.player.player

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.AudioFormat
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.data.UsbAudioManager
import Akari.NCM.player.data.UserSessionManager
import android.content.Context
import android.os.Looper
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InsertAsNextQueueTest {

    private lateinit var context: Context
    private lateinit var sessionManager: UserSessionManager
    private lateinit var ncmApi: NcmApi
    private lateinit var usbAudioManager: UsbAudioManager
    private lateinit var playerEngine: AmePlayerEngine

    private fun track(id: String): PlayableMedia.LocalNcm = PlayableMedia.LocalNcm(
        id = id,
        title = "Track $id",
        artist = "Artist $id",
        album = "Album $id",
        uri = "file:///storage/emulated/0/Music/$id.flac",
        format = AudioFormat.FLAC,
        isNcm = false,
        durationMs = 180_000L
    )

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
    fun pureHelper_shuffleInsertAndMove_preservesExistingRelativeOrder() {
        // Queue ABCD -> insert E -> AEBCD
        val afterE = AmePlayerEngine.computeShuffledOrderForInsertNext(
            currentOrder = listOf(0, 1, 2, 3),
            currentPlaylistIndex = 0,
            targetPlaylistIndex = 4
        )
        assertArrayEquals(intArrayOf(0, 4, 1, 2, 3), afterE)

        // Queue AEBCD -> insert C (index 2) -> ACEBD
        val afterC = AmePlayerEngine.computeShuffledOrderForInsertNext(
            currentOrder = afterE.toList(),
            currentPlaylistIndex = 0,
            targetPlaylistIndex = 2
        )
        assertArrayEquals(intArrayOf(0, 2, 4, 1, 3), afterC)
    }

    @Test
    fun sequentialMode_insertNewThenMoveExisting_matchesAEBCDThenACEBD_withoutDuplicates() {
        val list = listOf(track("A"), track("B"), track("C"), track("D"))
        playerEngine.loadPlaylist(list, startIndex = 0)
        shadowOf(Looper.getMainLooper()).idle()

        // ABCD + E -> AEBCD
        playerEngine.insertAsNext(track("E"))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("A", "E", "B", "C", "D"), playerEngine.playlist.value.map { it.id })
        assertEquals(0, playerEngine.currentIndex.value)

        // AEBCD + C -> ACEBD (moved, not duplicated)
        playerEngine.insertAsNext(track("C"))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("A", "C", "E", "B", "D"), playerEngine.playlist.value.map { it.id })
        assertEquals(0, playerEngine.currentIndex.value)

        // Inserting currently playing A is a no-op
        playerEngine.insertAsNext(track("A"))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("A", "C", "E", "B", "D"), playerEngine.playlist.value.map { it.id })
    }

    @Test
    fun sequentialMode_moveTrackBeforeCurrent_updatesCurrentIndexAndPlacesRightAfterCurrent() {
        val list = listOf(track("C"), track("A"), track("B"), track("D"))
        playerEngine.loadPlaylist(list, startIndex = 1)
        shadowOf(Looper.getMainLooper()).idle()

        // CABD (current=A at 1) + C -> ACBD (current=A at 0)
        playerEngine.insertAsNext(track("C"))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("A", "C", "B", "D"), playerEngine.playlist.value.map { it.id })
        assertEquals(0, playerEngine.currentIndex.value)
    }

    @Test
    fun shuffleMode_insertNewAndMoveExisting_updatesShuffleQueueWithoutReshufflingOrDuplicating() {
        val list = listOf(track("A"), track("B"), track("C"), track("D"))
        playerEngine.loadPlaylist(list, startIndex = 0)
        shadowOf(Looper.getMainLooper()).idle()

        playerEngine.toggleShuffle()
        shadowOf(Looper.getMainLooper()).idle()
        // Pin deterministic shuffle order: A(0), B(1), C(2), D(3)
        playerEngine.player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(intArrayOf(0, 1, 2, 3), 1L))
        shadowOf(Looper.getMainLooper()).idle()

        // ABCD + E -> AEBCD in shuffle order
        playerEngine.insertAsNext(track("E"))
        shadowOf(Looper.getMainLooper()).idle()
        val idsAfterE = playerEngine.shuffledOrderIndices.value.map { playerEngine.playlist.value[it].id }
        assertEquals(listOf("A", "E", "B", "C", "D"), idsAfterE)
        assertEquals(5, playerEngine.playlist.value.size)

        // AEBCD + C -> ACEBD in shuffle order, no duplicate in underlying playlist
        playerEngine.insertAsNext(track("C"))
        shadowOf(Looper.getMainLooper()).idle()
        val idsAfterC = playerEngine.shuffledOrderIndices.value.map { playerEngine.playlist.value[it].id }
        assertEquals(listOf("A", "C", "E", "B", "D"), idsAfterC)
        assertEquals(5, playerEngine.playlist.value.size)

        // Calling insertAsNext(C) again does not duplicate
        playerEngine.insertAsNext(track("C"))
        shadowOf(Looper.getMainLooper()).idle()
        val idsAfterC2 = playerEngine.shuffledOrderIndices.value.map { playerEngine.playlist.value[it].id }
        assertEquals(listOf("A", "C", "E", "B", "D"), idsAfterC2)
        assertEquals(5, playerEngine.playlist.value.size)
    }
}
