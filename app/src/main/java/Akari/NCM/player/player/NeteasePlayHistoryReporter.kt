package Akari.NCM.player.player

import Akari.NCM.player.api.NeteaseScrobble
import Akari.NCM.player.api.NeteaseScrobbleIdentity
import Akari.NCM.player.api.NeteaseScrobbleUploader
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.PlayableMedia
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

private const val REPORTER_TAG = "AME_PLAY_HISTORY"
private const val REPORT_QUEUE_CAPACITY = 64
internal const val NETEASE_SCROBBLE_MIN_LISTENED_MS = 10_000L
internal const val NETEASE_SCROBBLE_COMPLETE_RATIO = 0.80

/**
 * Tracks real active playback duration (excluding pause/buffering/inter-track gaps) and dispatches
 * NetEase NCBL scrobble uploads serially on a background coroutine without ever blocking playback.
 *
 * Adapted from cwuom/NeriPlayer (#865).
 */
internal class NeteasePlayHistoryReporter(
    scope: CoroutineScope,
    private val cookieProvider: () -> String,
    private val deviceNameProvider: () -> String,
    private val uploader: NeteaseScrobbleUploader = NeteaseScrobbleUploader(),
    private val monoClockMs: () -> Long = SystemClock::elapsedRealtime,
    private val dispatchScrobble: (suspend (NeteaseScrobbleIdentity, NeteaseScrobble) -> Unit)? = null
) {
    private data class ActiveSession(
        val mediaKey: String,
        val songId: Long,
        val durationMs: Long,
        var accumulatedMs: Long = 0L,
        var playingSinceMs: Long? = null,
        var reported: Boolean = false
    )

    @Volatile
    private var enabled: Boolean = false
    private var activeSession: ActiveSession? = null

    private val queue = Channel<NeteaseScrobble>(
        capacity = REPORT_QUEUE_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    private val consumer = scope.launch(Dispatchers.IO) {
        for (scrobble in queue) {
            if (!enabled) continue
            val identity = NeteaseScrobbleIdentity.fromCookieString(
                rawCookie = cookieProvider(),
                deviceName = deviceNameProvider()
            ) ?: continue
            try {
                val customDispatch = dispatchScrobble
                if (customDispatch != null) {
                    customDispatch(identity, scrobble)
                } else {
                    uploader.upload(identity, scrobble)
                }
                AppLogger.i(
                    REPORTER_TAG,
                    "Reported NetEase NCBL scrobble: songId=${scrobble.songId}, " +
                        "listenedSec=${scrobble.listenedSec}, durationSec=${scrobble.durationSec}, completed=${scrobble.completed}"
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                AppLogger.w(
                    REPORTER_TAG,
                    "NetEase NCBL scrobble failed for songId=${scrobble.songId}: ${error.message ?: error.javaClass.simpleName}"
                )
            }
        }
    }

    fun setEnabled(newEnabled: Boolean) = synchronized(this) {
        if (newEnabled == enabled) return@synchronized
        enabled = newEnabled
        // Reset session on any toggle so playback prior to enabling is not retroactively reported
        activeSession = null
    }

    fun onTrackChanged(media: PlayableMedia?, isPlaying: Boolean, durationMs: Long) {
        val toReport = synchronized(this) {
            val now = monoClockMs()
            val finished = finalizeSessionLocked(now, completedOverride = false)
            activeSession = if (enabled && media != null) {
                createSessionIfEligible(media, isPlaying, durationMs, now)
            } else {
                null
            }
            finished
        }
        toReport?.let { enqueue(it) }
    }

    fun onTrackAutoTransition(nextMedia: PlayableMedia?, isPlaying: Boolean, nextDurationMs: Long) {
        val toReport = synchronized(this) {
            val now = monoClockMs()
            val finished = finalizeSessionLocked(now, completedOverride = true)
            activeSession = if (enabled && nextMedia != null) {
                createSessionIfEligible(nextMedia, isPlaying, nextDurationMs, now)
            } else {
                null
            }
            finished
        }
        toReport?.let { enqueue(it) }
    }

    fun onPlayingChanged(isPlaying: Boolean) = synchronized(this) {
        val session = activeSession ?: return@synchronized
        val now = monoClockMs()
        if (isPlaying) {
            if (session.playingSinceMs == null) {
                session.playingSinceMs = now
            }
        } else {
            flushElapsedLocked(session, now)
        }
    }

    fun onDurationKnown(media: PlayableMedia?, durationMs: Long) = synchronized(this) {
        if (durationMs <= 0L || media == null) return@synchronized
        val session = activeSession ?: return@synchronized
        if (session.mediaKey == mediaKey(media) && session.durationMs <= 0L) {
            activeSession = session.copy(durationMs = durationMs)
        }
    }

    fun onPlaybackEnded() {
        val toReport = synchronized(this) {
            val now = monoClockMs()
            val finished = finalizeSessionLocked(now, completedOverride = true)
            activeSession = null
            finished
        }
        toReport?.let { enqueue(it) }
    }

    fun close() {
        synchronized(this) {
            enabled = false
            activeSession = null
        }
        queue.cancel()
        consumer.cancel()
    }

    private fun createSessionIfEligible(
        media: PlayableMedia,
        isPlaying: Boolean,
        durationMs: Long,
        nowMs: Long
    ): ActiveSession? {
        val songId = resolveNeteaseSongId(media) ?: return null
        val effectiveDuration = durationMs.takeIf { it > 0L } ?: media.durationMs.coerceAtLeast(0L)
        return ActiveSession(
            mediaKey = mediaKey(media),
            songId = songId,
            durationMs = effectiveDuration,
            accumulatedMs = 0L,
            playingSinceMs = if (isPlaying) nowMs else null
        )
    }

    private fun flushElapsedLocked(session: ActiveSession, nowMs: Long) {
        val startedAt = session.playingSinceMs ?: return
        val delta = (nowMs - startedAt).coerceAtLeast(0L)
        session.accumulatedMs += delta
        session.playingSinceMs = null
    }

    private fun finalizeSessionLocked(nowMs: Long, completedOverride: Boolean): NeteaseScrobble? {
        val session = activeSession ?: return null
        if (!enabled || session.reported) return null
        flushElapsedLocked(session, nowMs)
        val listenedMs = session.accumulatedMs
        if (listenedMs < NETEASE_SCROBBLE_MIN_LISTENED_MS) return null
        val durationMs = session.durationMs
        val completed = completedOverride ||
            (durationMs > 0L && listenedMs.toDouble() >= durationMs.toDouble() * NETEASE_SCROBBLE_COMPLETE_RATIO)
        session.reported = true
        return NeteaseScrobble(
            songId = session.songId,
            listenedSec = (listenedMs / 1000L).coerceAtLeast(1L),
            durationSec = (durationMs / 1000L).coerceAtLeast(0L),
            completed = completed
        )
    }

    private fun enqueue(scrobble: NeteaseScrobble) {
        if (!enabled) return
        queue.trySend(scrobble)
    }

    companion object {
        private fun mediaKey(media: PlayableMedia): String = when (media) {
            is PlayableMedia.Online -> "online:${media.id}"
            is PlayableMedia.LocalNcm -> "local:${media.id}:${media.uri}"
        }

        /**
         * Resolves a genuine NetEase song ID. Plain local audio files without embedded NCM metadata
         * use URI hashCode as their id and must not be scrobbled as NetEase songs.
         */
        internal fun resolveNeteaseSongId(media: PlayableMedia): Long? = when (media) {
            is PlayableMedia.Online -> media.id.toLongOrNull()?.takeIf { it > 0L }
            is PlayableMedia.LocalNcm -> {
                if (!media.isNcm && !media.hasEmbeddedNcmMetadata) {
                    null
                } else if (media.id == media.uri.hashCode().toString()) {
                    null
                } else {
                    media.id.toLongOrNull()?.takeIf { it > 0L }
                }
            }
        }
    }
}
