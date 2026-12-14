package Akari.NCM.player.ui

import Akari.NCM.player.core.AudioFormat
import Akari.NCM.player.core.LyricLine
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.data.PlaylistManager
import Akari.NCM.player.ui.screen.LYRIC_MANUAL_SCROLL_RESUME_DELAY_MS
import Akari.NCM.player.ui.screen.LyricTranslateButtonMode
import Akari.NCM.player.ui.screen.formatLyricsForCopy
import Akari.NCM.player.ui.screen.resolveLyricTranslateButtonMode
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PlayerLyricsCopyAndPlaylistManageTest {

    @Test
    fun `resolveLyricTranslateButtonMode covers all four translation and romaji combinations`() {
        assertEquals(
            LyricTranslateButtonMode.HIDDEN,
            resolveLyricTranslateButtonMode(hasTranslation = false, hasRomaji = false)
        )
        assertEquals(
            LyricTranslateButtonMode.DIRECT_TRANSLATION,
            resolveLyricTranslateButtonMode(hasTranslation = true, hasRomaji = false)
        )
        assertEquals(
            LyricTranslateButtonMode.DIRECT_ROMAJI,
            resolveLyricTranslateButtonMode(hasTranslation = false, hasRomaji = true)
        )
        assertEquals(
            LyricTranslateButtonMode.MENU_BOTH,
            resolveLyricTranslateButtonMode(hasTranslation = true, hasRomaji = true)
        )
    }

    @Test
    fun `formatLyricsForCopy formats lines in chronological order without extra punctuation`() {
        val lines = listOf(
            LyricLine(timeMs = 1000L, text = "歌词原文A", translation = "歌词翻译A", romaji = "歌词注音A"),
            LyricLine(timeMs = 2000L, text = "歌词原文B", translation = "歌词翻译B", romaji = "歌词注音B"),
            LyricLine(timeMs = 3000L, text = "歌词原文C", translation = null, romaji = "歌词注音C")
        )

        val both = formatLyricsForCopy(
            lines = lines,
            selectedIndices = setOf(1, 0),
            includeTranslation = true,
            includeRomaji = true
        )
        assertEquals(
            "歌词原文A\n歌词翻译A\n歌词注音A\n歌词原文B\n歌词翻译B\n歌词注音B",
            both
        )

        val originalOnly = formatLyricsForCopy(
            lines = lines,
            selectedIndices = setOf(0, 2),
            includeTranslation = false,
            includeRomaji = false
        )
        assertEquals("歌词原文A\n歌词原文C", originalOnly)

        val transOnly = formatLyricsForCopy(
            lines = lines,
            selectedIndices = setOf(0, 2),
            includeTranslation = true,
            includeRomaji = false
        )
        assertEquals("歌词原文A\n歌词翻译A\n歌词原文C", transOnly)
    }

    @Test
    fun `manual lyric scroll resume delay is exactly 10 seconds`() {
        assertEquals(10_000L, LYRIC_MANUAL_SCROLL_RESUME_DELAY_MS)
    }

    @Test
    fun `PlaylistManager reorder, batch delete, batch add, and cloud UID detection work accurately`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val manager = PlaylistManager(context)

        val p1 = manager.createPlaylist("歌单 A")
        val p2 = manager.createPlaylist("歌单 B")
        val p3 = manager.createPlaylist("歌单 C")

        // Reorder via setPlaylistOrder
        assertTrue(manager.setPlaylistOrder(listOf(p3.id, p1.id, p2.id)))
        assertEquals(listOf(p3.id, p1.id, p2.id), manager.playlists.value.map { it.id })

        // Reorder via index swap
        assertTrue(manager.reorderPlaylist(0, 2))
        assertEquals(listOf(p1.id, p2.id, p3.id), manager.playlists.value.map { it.id })

        // Cloud UID resolution & guard
        val onlineSong = PlayableMedia.Online(id = "2752280109", title = "Ref:rain", artist = "Aimer", album = "Ref:rain")
        val embeddedLocal = PlayableMedia.LocalNcm(
            id = "1824473220",
            title = "Believe in you",
            artist = "nonoc",
            album = "Re:Zero",
            uri = "content://local/believe.flac",
            format = AudioFormat.FLAC,
            isNcm = false,
            hasEmbeddedNcmMetadata = true
        )
        val pureLocalUri = "content://local/unmatched_demo.mp3"
        val pureLocal = PlayableMedia.LocalNcm(
            id = pureLocalUri.hashCode().toString(),
            title = "demo",
            artist = "",
            album = "",
            uri = pureLocalUri,
            format = AudioFormat.MP3,
            isNcm = false,
            hasEmbeddedNcmMetadata = false
        )

        assertEquals(2752280109L, manager.resolveCloudSongId(onlineSong))
        assertEquals(1824473220L, manager.resolveCloudSongId(embeddedLocal))
        assertNull(manager.resolveCloudSongId(pureLocal))
        assertTrue(manager.canAddAllToCloudPlaylist(listOf(onlineSong, embeddedLocal)))
        assertFalse(manager.canAddAllToCloudPlaylist(listOf(onlineSong, pureLocal)))

        // Batch add deduplicates cleanly
        val addedFirst = manager.addSongsToPlaylist(p1.id, listOf(onlineSong, pureLocal))
        assertEquals(2, addedFirst)
        val addedSecond = manager.addSongsToPlaylist(p1.id, listOf(onlineSong, embeddedLocal))
        assertEquals(1, addedSecond)
        assertEquals(3, manager.playlists.value.first { it.id == p1.id }.songs.size)

        // Batch delete playlists
        val removed = manager.deletePlaylists(setOf(p1.id, p3.id))
        assertEquals(2, removed)
        assertEquals(listOf(p2.id), manager.playlists.value.map { it.id })
        assertNotNull(manager.playlists.value.firstOrNull { it.id == p2.id })
    }
}
