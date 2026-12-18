package Akari.NCM.player.player

import Akari.NCM.player.api.NeteaseScrobble
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaylistSourceType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class NeteasePlayHistoryReporterTest {

    private class InMemoryPendingStore(initial: List<NeteaseScrobble> = emptyList()) : PendingScrobbleStore {
        @Volatile
        var saved: List<NeteaseScrobble> = initial
        override fun load(): List<NeteaseScrobble> = saved
        override fun save(items: List<NeteaseScrobble>) {
            saved = items.toList()
        }
    }

    @Test
    fun `resolveNeteaseSongId prioritizes cloud playlist id and falls back to embedded id on local playlists`() {
        val online = PlayableMedia.Online(id = "1974443814", title = "Song", artist = "Artist", album = "Album")
        val cloudMatchedLocal = PlayableMedia.LocalNcm(
            id = "3460954062",
            title = "True Home, True World (Rework)",
            artist = "Artist",
            album = "Album",
            uri = "file:///storage/emulated/0/Music/track.flac",
            isNcm = false,
            hasEmbeddedNcmMetadata = false
        )
        val matchedNcm = PlayableMedia.LocalNcm(
            id = "1974443814",
            title = "Song",
            artist = "Artist",
            album = "Album",
            uri = "content://media/1",
            isNcm = true
        )
        val embeddedLocal = PlayableMedia.LocalNcm(
            id = "2670944688",
            title = "Unsinkable Memory",
            artist = "Artist",
            album = "Album",
            uri = "content://media/3",
            isNcm = false,
            hasEmbeddedNcmMetadata = true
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

        assertEquals(1974443814L, NeteasePlayHistoryReporter.resolveNeteaseSongId(online, PlaylistSourceType.ONLINE))
        assertEquals(3460954062L, NeteasePlayHistoryReporter.resolveNeteaseSongId(cloudMatchedLocal, PlaylistSourceType.ONLINE))
        assertNull(NeteasePlayHistoryReporter.resolveNeteaseSongId(cloudMatchedLocal, PlaylistSourceType.LOCAL))
        assertEquals(1974443814L, NeteasePlayHistoryReporter.resolveNeteaseSongId(matchedNcm, PlaylistSourceType.LOCAL))
        assertEquals(2670944688L, NeteasePlayHistoryReporter.resolveNeteaseSongId(embeddedLocal, PlaylistSourceType.LOCAL))
        assertNull(NeteasePlayHistoryReporter.resolveNeteaseSongId(plainLocal, PlaylistSourceType.ONLINE))
        assertNull(NeteasePlayHistoryReporter.resolveNeteaseSongId(plainLocal, PlaylistSourceType.LOCAL))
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
            wallClockMs = { 1_766_000_000_000L },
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
        reporter.onTrackChanged(track, isPlaying = true, durationMs = 100_000L, sourceType = PlaylistSourceType.ONLINE)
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
        assertEquals(1_766_000_000L, scrobble.recordedAtSec)
        assertTrue(scrobble.completed)

        reporter.close()
        scope.cancel()
    }

    @Test
    fun `defers upload while offline and flushes in order when network recovers`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var nowMs = 1_000L
        var wallMs = 1_766_001_000_000L
        val online = AtomicBoolean(false)
        val store = InMemoryPendingStore()
        val uploaded = CopyOnWriteArrayList<NeteaseScrobble>()
        val allDone = CompletableDeferred<Unit>()

        val reporter = NeteasePlayHistoryReporter(
            scope = scope,
            cookieProvider = { "MUSIC_U=token123; __csrf=csrf" },
            deviceNameProvider = { "Xiaomi 14" },
            monoClockMs = { nowMs },
            wallClockMs = { wallMs },
            isNetworkAvailable = { online.get() },
            pendingStore = store,
            dispatchScrobble = { _, scrobble ->
                uploaded.add(scrobble)
                if (uploaded.size == 2 && !allDone.isCompleted) {
                    allDone.complete(Unit)
                }
            }
        )

        val track1 = PlayableMedia.LocalNcm(
            id = "3460954062",
            title = "Track 1",
            artist = "Artist",
            album = "Album",
            uri = "file:///track1.flac",
            durationMs = 200_000L,
            isNcm = false,
            hasEmbeddedNcmMetadata = false
        )
        val track2 = PlayableMedia.LocalNcm(
            id = "2670944688",
            title = "Track 2",
            artist = "Artist",
            album = "Album",
            uri = "file:///track2.flac",
            durationMs = 180_000L,
            isNcm = false,
            hasEmbeddedNcmMetadata = false
        )

        reporter.setEnabled(true)
        reporter.onTrackChanged(track1, isPlaying = true, durationMs = 200_000L, sourceType = PlaylistSourceType.ONLINE)
        nowMs += 40_000L
        wallMs += 40_000L
        reporter.onTrackAutoTransition(track2, isPlaying = true, nextDurationMs = 180_000L, sourceType = PlaylistSourceType.ONLINE)
        nowMs += 30_000L
        wallMs += 30_000L
        reporter.onPlaybackEnded()

        delay(100L)
        assertTrue("Should not upload while offline", uploaded.isEmpty())
        assertEquals(2, reporter.pendingCount())
        assertEquals(2, store.saved.size)

        online.set(true)
        reporter.onNetworkAvailable()

        withTimeout(3_000L) { allDone.await() }
        assertEquals(listOf(3460954062L, 2670944688L), uploaded.map { it.songId })
        assertEquals(1_766_001_040L, uploaded[0].recordedAtSec)
        assertEquals(1_766_001_070L, uploaded[1].recordedAtSec)
        assertEquals(0, reporter.pendingCount())
        assertTrue(store.saved.isEmpty())

        reporter.close()
        scope.cancel()
    }

    @Test
    fun `defers and retries after transient IOException when network improves`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var nowMs = 1_000L
        val attempts = AtomicInteger(0)
        val succeeded = CompletableDeferred<NeteaseScrobble>()

        val reporter = NeteasePlayHistoryReporter(
            scope = scope,
            cookieProvider = { "MUSIC_U=token123; __csrf=csrf" },
            deviceNameProvider = { "Xiaomi 14" },
            monoClockMs = { nowMs },
            isNetworkAvailable = { true },
            retryDelayMs = { 50L },
            dispatchScrobble = { _, scrobble ->
                if (attempts.incrementAndGet() == 1) {
                    throw IOException("Simulated poor network timeout")
                }
                if (!succeeded.isCompleted) succeeded.complete(scrobble)
            }
        )

        val track = PlayableMedia.Online(
            id = "55555",
            title = "Retry Track",
            artist = "Artist",
            album = "Album",
            durationMs = 120_000L
        )
        reporter.setEnabled(true)
        reporter.onTrackChanged(track, isPlaying = true, durationMs = 120_000L, sourceType = PlaylistSourceType.ONLINE)
        nowMs += 20_000L
        reporter.onPlaybackEnded()

        val result = withTimeout(3_000L) { succeeded.await() }
        assertEquals(55555L, result.songId)
        assertEquals(2, attempts.get())
        assertEquals(0, reporter.pendingCount())

        reporter.close()
        scope.cancel()
    }

    @Test
    fun `restores persisted pending scrobbles and flushes once enabled`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val persisted = NeteaseScrobble(
            songId = 99999L,
            listenedSec = 42L,
            durationSec = 180L,
            completed = false,
            recordedAtSec = 1_766_000_123L
        )
        val store = InMemoryPendingStore(listOf(persisted))
        val received = CompletableDeferred<NeteaseScrobble>()

        val reporter = NeteasePlayHistoryReporter(
            scope = scope,
            cookieProvider = { "MUSIC_U=token123; __csrf=csrf" },
            deviceNameProvider = { "Xiaomi 14" },
            pendingStore = store,
            dispatchScrobble = { _, scrobble ->
                if (!received.isCompleted) received.complete(scrobble)
            }
        )

        assertEquals(1, reporter.pendingCount())
        reporter.setEnabled(true)

        val result = withTimeout(3_000L) { received.await() }
        assertEquals(persisted, result)
        assertTrue(store.saved.isEmpty())

        reporter.close()
        scope.cancel()
    }
}
