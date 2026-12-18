package Akari.NCM.player.player

import Akari.NCM.player.api.NeteaseScrobble
import Akari.NCM.player.core.PlayableMedia
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeteasePlayHistoryReporterTest {

    @Test
    fun `resolveNeteaseSongId filters out plain local files with hash ids`() {
        val online = PlayableMedia.Online(id = "1974443814", title = "Song", artist = "Artist", album = "Album")
        val matchedNcm = PlayableMedia.LocalNcm(
            id = "1974443814",
            title = "Song",
            artist = "Artist",
            album = "Album",
            uri = "content://media/1",
            isNcm = true
        )
        val plainLocal = PlayableMedia.LocalNcm(
            id = "content://media/2".hashCode().toString(),
            title = "Local",
            artist = "",
            album = "",
            uri = "content://media/2",
            isNcm = false,
            hasEmbeddedNcmMetadata = false
        )

        assertEquals(1974443814L, NeteasePlayHistoryReporter.resolveNeteaseSongId(online))
        assertEquals(1974443814L, NeteasePlayHistoryReporter.resolveNeteaseSongId(matchedNcm))
        assertNull(NeteasePlayHistoryReporter.resolveNeteaseSongId(plainLocal))
    }

    @Test
    fun `accumulates only active playing time excluding pause and reports on track end`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var nowMs = 1_000L
        val received = CompletableDeferred<NeteaseScrobble>()
        val reporter = NeteasePlayHistoryReporter(
            scope = scope,
            cookieProvider = { "MUSIC_U=token123; __csrf=csrf" },
            deviceNameProvider = { "Xiaomi 14" },
            monoClockMs = { nowMs },
            dispatchScrobble = { _, scrobble ->
                if (!received.isCompleted) received.complete(scrobble)
            }
        )

        val track = PlayableMedia.Online(
            id = "12345",
            title = "Test",
            artist = "Artist",
            album = "Album",
            durationMs = 100_000L
        )
        reporter.setEnabled(true)
        reporter.onTrackChanged(track, isPlaying = true, durationMs = 100_000L)
        nowMs += 30_000L
        reporter.onPlayingChanged(false)
        // 50 seconds paused should not be counted
        nowMs += 50_000L
        reporter.onPlayingChanged(true)
        nowMs += 25_000L
        reporter.onPlaybackEnded()

        val scrobble = withTimeout(3_000L) { received.await() }
        assertEquals(12345L, scrobble.songId)
        assertEquals(55L, scrobble.listenedSec)
        assertEquals(100L, scrobble.durationSec)
        assertTrue(scrobble.completed)

        reporter.close()
        scope.cancel()
    }
}
