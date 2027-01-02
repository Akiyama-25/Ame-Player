package Akari.NCM.player.player

import Akari.NCM.player.api.ResolvedSongUrl
import Akari.NCM.player.core.AudioFormatInfo
import Akari.NCM.player.core.PlayableMedia
import androidx.media3.common.C
import androidx.media3.extractor.DefaultExtractorsFactory

/**
 * Playback seeking and duration resolution utilities for tracks with missing or incomplete
 * container/tag metadata (e.g., unmatched NetEase Cloud Drive audio, raw ADTS AAC, or untagged MP3).
 */
internal object PlaybackSeekSupport {

    /**
     * Enables constant-bitrate approximate seeking (including unknown Content-Length fallback)
     * across MP3, ADTS (AAC), and AMR extractors so untagged tracks remain seekable with duration.
     */
    fun createExtractorsFactory(): DefaultExtractorsFactory =
        DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)

    /**
     * Resolves the most reliable track duration in milliseconds using a strict fallback hierarchy:
     * 1. ExoPlayer extractor duration (`playerDurationMs != C.TIME_UNSET && > 0`)
     * 2. Asynchronously probed container duration (`probedDurationMs`)
     * 3. Server-reported duration from `/song/url/v1` (`resolvedDetails.durationMs`)
     * 4. Media item metadata duration (`media.durationMs`)
     * 5. Estimated duration from file size & bitrate (`resolvedDetails` or `audioFormatInfo`)
     */
    fun resolveEffectiveDurationMs(
        playerDurationMs: Long,
        media: PlayableMedia?,
        resolvedDetails: ResolvedSongUrl? = null,
        probedDurationMs: Long? = null,
        audioFormatInfo: AudioFormatInfo? = null
    ): Long {
        if (playerDurationMs != C.TIME_UNSET && playerDurationMs > 0L) {
            return playerDurationMs
        }
        probedDurationMs?.takeIf { it > 0L }?.let { return it }
        resolvedDetails?.durationMs?.takeIf { it > 0L }?.let { return it }
        media?.durationMs?.takeIf { it > 0L }?.let { return it }
        resolvedDetails?.effectiveDurationMs?.takeIf { it > 0L }?.let { return it }
        if (audioFormatInfo != null && audioFormatInfo.fileSizeBytes > 0L && audioFormatInfo.bitrateKbps > 0) {
            val estimated = (audioFormatInfo.fileSizeBytes * 8L) / audioFormatInfo.bitrateKbps.toLong()
            if (estimated > 0L) return estimated
        }
        return 0L
    }

    /**
     * Maps NetEase audio format names to standard MIME types for Media3 extractor prioritization
     * when reading from disk cache or extensionless proxy URIs.
     */
    fun mimeTypeForFormat(formatType: String?): String? = when (formatType?.trim()?.lowercase()) {
        "mp3", "mpeg" -> "audio/mpeg"
        "aac" -> "audio/aac"
        "m4a", "mp4" -> "audio/mp4"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "ogg", "opus" -> "audio/ogg"
        "amr" -> "audio/amr"
        "webm", "mka" -> "audio/webm"
        else -> null
    }

    /**
     * Clamps a requested seek target safely. When ExoPlayer has `C.TIME_UNSET` duration under
     * approximate CBR seeking, trims 500ms off the estimated upper bound to avoid seeking past EOF
     * (HTTP 416 / ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE).
     */
    fun clampSeekTargetMs(
        requestedMs: Long,
        playerDurationMs: Long,
        effectiveDurationMs: Long
    ): Long {
        val nonNegative = requestedMs.coerceAtLeast(0L)
        if (playerDurationMs != C.TIME_UNSET && playerDurationMs > 0L) {
            return nonNegative.coerceAtMost(playerDurationMs)
        }
        if (effectiveDurationMs > 1_000L) {
            return nonNegative.coerceAtMost(effectiveDurationMs - 500L)
        }
        return nonNegative
    }
}
