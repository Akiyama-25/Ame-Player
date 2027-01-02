package Akari.NCM.player.player

import Akari.NCM.player.api.NeteaseScrobble
import Akari.NCM.player.api.NeteaseScrobbleIdentity
import Akari.NCM.player.api.NeteaseScrobbleUploader
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaylistSourceType
import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException

private const val REPORTER_TAG = "AME_PLAY_HISTORY"
private const val REPORT_QUEUE_CAPACITY = 64
private const val MAX_RETRY_ATTEMPTS = 5
internal const val NETEASE_SCROBBLE_MIN_LISTENED_MS = 10_000L
internal const val NETEASE_SCROBBLE_COMPLETE_RATIO = 0.80

internal interface PendingScrobbleStore {
    fun load(): List<NeteaseScrobble>
    fun save(items: List<NeteaseScrobble>)
}

internal class SharedPrefsPendingScrobbleStore(context: Context) : PendingScrobbleStore {
    private val prefs = context.getSharedPreferences("ame_scrobble_prefs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    override fun load(): List<NeteaseScrobble> {
        val raw = prefs.getString(KEY_PENDING, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<NeteaseScrobble>>(raw) }.getOrDefault(emptyList())
    }

    override fun save(items: List<NeteaseScrobble>) {
        if (items.isEmpty()) {
            prefs.edit().remove(KEY_PENDING).apply()
        } else {
            prefs.edit().putString(KEY_PENDING, json.encodeToString(items)).apply()
        }
    }

    companion object {
        private const val KEY_PENDING = "pending_netease_scrobbles_json"
    }
}

/**
 * Tracks real active playback duration (excluding pause/buffering/inter-track gaps) and dispatches
 * NetEase NCBL scrobble uploads serially on a background coroutine without ever blocking playback.
 * When the network is unavailable or unstable, pending scrobbles are deferred and retried once
 * connectivity improves.
 *
 * Adapted from cwuom/NeriPlayer (#865).
 */
internal class NeteasePlayHistoryReporter(
    private val scope: CoroutineScope,
    private val cookieProvider: () -> String,
    private val deviceNameProvider: () -> String,
    private val uploader: NeteaseScrobbleUploader = NeteaseScrobbleUploader(),
    private val monoClockMs: () -> Long = SystemClock::elapsedRealtime,
    private val wallClockMs: () -> Long = System::currentTimeMillis,
    private val isNetworkAvailable: () -> Boolean = { true },
    private val pendingStore: PendingScrobbleStore? = null,
    private val retryDelayMs: (attempt: Int) -> Long = { attempt ->
        (15_000L shl (attempt - 1).coerceAtMost(3)).coerceAtMost(120_000L)
    },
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

    private data class PendingScrobble(
        val scrobble: NeteaseScrobble,
        var attempts: Int = 0
    )

    @Volatile
    private var enabled: Boolean = false
    private var activeSession: ActiveSession? = null
    private val pendingQueue = ArrayDeque<PendingScrobble>()
    private var retryJob: Job? = null

    private val drainSignal = Channel<Unit>(Channel.CONFLATED)

    init {
        val persisted = pendingStore?.load().orEmpty()
        if (persisted.isNotEmpty()) {
            synchronized(this) {
                persisted.takeLast(REPORT_QUEUE_CAPACITY).forEach {
                    pendingQueue.addLast(PendingScrobble(it))
                }
            }
        }
    }

    private val consumer = scope.launch(Dispatchers.IO) {
        for (signal in drainSignal) {
            drainPending()
        }
    }

    private suspend fun drainPending() {
        while (enabled) {
            val pendingInfo = synchronized(this) {
                val head = pendingQueue.firstOrNull() ?: return
                head to pendingQueue.size
            }
            val (head, pendingCount) = pendingInfo

            if (!isNetworkAvailable()) {
                AppLogger.i(
                    REPORTER_TAG,
                    "Network unavailable, deferring $pendingCount NetEase NCBL scrobble(s) until network recovers"
                )
                return
            }

            val identity = NeteaseScrobbleIdentity.fromCookieString(
                rawCookie = cookieProvider(),
                deviceName = deviceNameProvider()
            )
            if (identity == null) {
                AppLogger.d(
                    REPORTER_TAG,
                    "Skipping NetEase NCBL scrobble for songId=${head.scrobble.songId}: not logged in"
                )
                popHeadAndPersist(head)
                continue
            }

            try {
                val customDispatch = dispatchScrobble
                if (customDispatch != null) {
                    customDispatch(identity, head.scrobble)
                } else {
                    uploader.upload(identity, head.scrobble)
                }
                popHeadAndPersist(head)
                AppLogger.i(
                    REPORTER_TAG,
                    "Reported NetEase NCBL scrobble: songId=${head.scrobble.songId}, " +
                        "listenedSec=${head.scrobble.listenedSec}, durationSec=${head.scrobble.durationSec}, " +
                        "completed=${head.scrobble.completed}"
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: IOException) {
                val attempts = synchronized(this) {
                    head.attempts += 1
                    head.attempts
                }
                if (attempts >= MAX_RETRY_ATTEMPTS) {
                    popHeadAndPersist(head)
                    AppLogger.w(
                        REPORTER_TAG,
                        "Dropping NetEase NCBL scrobble for songId=${head.scrobble.songId} " +
                            "after $attempts failed attempts: ${error.message ?: error.javaClass.simpleName}"
                    )
                    continue
                }
                AppLogger.w(
                    REPORTER_TAG,
                    "Deferred NetEase NCBL scrobble for songId=${head.scrobble.songId} " +
                        "(attempt $attempts/$MAX_RETRY_ATTEMPTS, waiting for better network): " +
                        (error.message ?: error.javaClass.simpleName)
                )
                if (isNetworkAvailable()) {
                    scheduleRetry(attempts)
                }
                return
            } catch (error: Exception) {
                popHeadAndPersist(head)
                AppLogger.w(
                    REPORTER_TAG,
                    "NetEase NCBL scrobble failed for songId=${head.scrobble.songId}: " +
                        (error.message ?: error.javaClass.simpleName)
                )
            }
        }
    }

    private fun popHeadAndPersist(expected: PendingScrobble) {
        val snapshot = synchronized(this) {
            if (pendingQueue.firstOrNull() === expected) {
                pendingQueue.removeFirst()
            } else {
                pendingQueue.remove(expected)
            }
            pendingQueue.map { it.scrobble }
        }
        persistPending(snapshot)
    }

    private fun persistPending(snapshot: List<NeteaseScrobble>) {
        runCatching { pendingStore?.save(snapshot) }
    }

    private fun scheduleRetry(attempt: Int) {
        val delayDuration = retryDelayMs(attempt).coerceAtLeast(0L)
        synchronized(this) {
            retryJob?.cancel()
            retryJob = scope.launch(Dispatchers.IO) {
                delay(delayDuration)
                if (enabled && isNetworkAvailable()) {
                    drainSignal.trySend(Unit)
                }
            }
        }
    }

    fun setEnabled(newEnabled: Boolean) {
        val shouldDrain = synchronized(this) {
            if (newEnabled == enabled) return
            enabled = newEnabled
            // Reset session on any toggle so playback prior to enabling is not retroactively reported
            activeSession = null
            if (!newEnabled) {
                retryJob?.cancel()
                retryJob = null
                false
            } else {
                pendingQueue.isNotEmpty()
            }
        }
        if (shouldDrain) {
            drainSignal.trySend(Unit)
        }
    }

    fun onNetworkAvailable() {
        val shouldDrain = synchronized(this) {
            if (!enabled || pendingQueue.isEmpty()) return
            retryJob?.cancel()
            retryJob = null
            true
        }
        if (shouldDrain) {
            drainSignal.trySend(Unit)
        }
    }

    fun onTrackChanged(
        media: PlayableMedia?,
        isPlaying: Boolean,
        durationMs: Long,
        sourceType: PlaylistSourceType = PlaylistSourceType.LOCAL
    ) {
        val toReport = synchronized(this) {
            val now = monoClockMs()
            val finished = finalizeSessionLocked(now, completedOverride = false)
            activeSession = if (enabled && media != null) {
                createSessionIfEligible(media, isPlaying, durationMs, now, sourceType)
            } else {
                null
            }
            finished
        }
        toReport?.let { enqueue(it) }
    }

    fun onTrackAutoTransition(
        nextMedia: PlayableMedia?,
        isPlaying: Boolean,
        nextDurationMs: Long,
        sourceType: PlaylistSourceType = PlaylistSourceType.LOCAL
    ) {
        val toReport = synchronized(this) {
            val now = monoClockMs()
            val finished = finalizeSessionLocked(now, completedOverride = true)
            activeSession = if (enabled && nextMedia != null) {
                createSessionIfEligible(nextMedia, isPlaying, nextDurationMs, now, sourceType)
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

    fun pendingCount(): Int = synchronized(this) { pendingQueue.size }

    fun close() {
        synchronized(this) {
            enabled = false
            activeSession = null
            retryJob?.cancel()
            retryJob = null
        }
        drainSignal.close()
        consumer.cancel()
    }

    private fun createSessionIfEligible(
        media: PlayableMedia,
        isPlaying: Boolean,
        durationMs: Long,
        nowMs: Long,
        sourceType: PlaylistSourceType
    ): ActiveSession? {
        val songId = resolveNeteaseSongId(media, sourceType)
        if (songId == null) {
            AppLogger.d(
                REPORTER_TAG,
                "Skipping NetEase NCBL tracking for '${media.title}': no eligible songId (sourceType=$sourceType)"
            )
            return null
        }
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
            completed = completed,
            recordedAtSec = (wallClockMs() / 1000L).coerceAtLeast(0L)
        )
    }

    private fun enqueue(scrobble: NeteaseScrobble) {
        if (!enabled) return
        val snapshot = synchronized(this) {
            while (pendingQueue.size >= REPORT_QUEUE_CAPACITY) {
                pendingQueue.removeFirst()
            }
            pendingQueue.addLast(PendingScrobble(scrobble))
            pendingQueue.map { it.scrobble }
        }
        persistPending(snapshot)
        drainSignal.trySend(Unit)
    }

    companion object {
        private fun mediaKey(media: PlayableMedia): String = when (media) {
            is PlayableMedia.Online -> "online:${media.id}"
            is PlayableMedia.LocalNcm -> "local:${media.id}:${media.uri}"
        }

        /**
         * Resolves a genuine NetEase song ID:
         * - Online tracks always carry their NetEase song ID.
         * - Cloud playlist tracks (PlaylistSourceType.ONLINE) carry their NetEase song ID even when
         *   matched to a local downloaded file without embedded NCM tags.
         * - Local playlist tracks fall back to embedded NCM / 163key metadata only, rejecting plain
         *   local audio files whose synthetic id is derived from URI hashCode.
         */
        internal fun resolveNeteaseSongId(
            media: PlayableMedia,
            sourceType: PlaylistSourceType = PlaylistSourceType.LOCAL
        ): Long? {
            return when (media) {
                is PlayableMedia.Online -> {
                    if (media.isCloudUnmatched) null
                    else media.id.toLongOrNull()?.takeIf { it > 0L }
                }
                is PlayableMedia.LocalNcm -> {
                    val parsedId = media.id.toLongOrNull()?.takeIf { it > 0L } ?: return null
                    if (media.id == media.uri.hashCode().toString()) return null
                    when (sourceType) {
                        PlaylistSourceType.ONLINE -> parsedId
                        PlaylistSourceType.LOCAL, PlaylistSourceType.NONE -> {
                            if (media.isNcm || media.hasEmbeddedNcmMetadata) parsedId else null
                        }
                    }
                }
            }
        }
    }
}
