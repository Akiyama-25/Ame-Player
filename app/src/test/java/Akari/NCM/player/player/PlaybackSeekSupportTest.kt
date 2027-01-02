package Akari.NCM.player.player

import Akari.NCM.player.api.ResolvedSongUrl
import Akari.NCM.player.core.AudioFormatInfo
import Akari.NCM.player.core.AudioQualityClassifier
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaylistSourceType
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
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
@Config(sdk = [34])
class PlaybackSeekSupportTest {

    @Test
    fun configuredExtractorsFactoryMakesMetadataFreeAdtsAacSeekableWithDuration() {
        val rawAdts = buildSyntheticAdts48kHzStereo(frameCount = 100, frameSize = 64)

        // Baseline bare DefaultExtractorsFactory leaves ADTS unseekable with TIME_UNSET duration
        val baselineSeekMap = extractSeekMap(
            factory = DefaultExtractorsFactory(),
            bytes = rawAdts,
            reportedLength = rawAdts.size.toLong()
        )
        assertNotNull(baselineSeekMap)
        assertFalse(baselineSeekMap!!.isSeekable)
        assertEquals(C.TIME_UNSET, baselineSeekMap.durationUs)

        // Configured factory enables CBR duration & full seeking
        val fixedSeekMap = extractSeekMap(
            factory = PlaybackSeekSupport.createExtractorsFactory(),
            bytes = rawAdts,
            reportedLength = rawAdts.size.toLong()
        )
        assertNotNull(fixedSeekMap)
        assertTrue(fixedSeekMap!!.isSeekable)
        assertTrue("Expected durationUs > 2s, was ${fixedSeekMap.durationUs}", fixedSeekMap.durationUs in 2_000_000L..2_300_000L)

        // Even when HTTP Content-Length is unknown (C.LENGTH_UNSET), CBR seeking remains enabled
        val unknownLengthSeekMap = extractSeekMap(
            factory = PlaybackSeekSupport.createExtractorsFactory(),
            bytes = rawAdts,
            reportedLength = C.LENGTH_UNSET.toLong()
        )
        assertNotNull(unknownLengthSeekMap)
        assertTrue(unknownLengthSeekMap!!.isSeekable)
    }

    @Test
    fun resolvesEffectiveDurationWithStrictFallbackPriority() {
        val untaggedCloud = PlayableMedia.Online(
            id = "50002",
            title = "Crystal Snow",
            artist = "未知歌手",
            album = "",
            durationMs = 0L,
            isCloudDrive = true,
            isCloudUnmatched = true,
            cloudFileId = 50002L
        )
        val detailsWithTime = ResolvedSongUrl(
            url = "https://cdn.example.com/track.aac",
            bitrate = 320,
            bitrateBps = 320_000,
            size = 8_000_000L,
            durationMs = 215_000L
        )
        val detailsSizeBitrateOnly = ResolvedSongUrl(
            url = "https://cdn.example.com/track.aac",
            bitrate = 320,
            bitrateBps = 320_000,
            size = 8_000_000L,
            durationMs = null
        )

        // 1. ExoPlayer duration takes highest priority
        assertEquals(
            210_000L,
            PlaybackSeekSupport.resolveEffectiveDurationMs(
                playerDurationMs = 210_000L,
                media = untaggedCloud.copy(durationMs = 190_000L),
                resolvedDetails = detailsWithTime,
                probedDurationMs = 205_000L
            )
        )

        // 2. Probed duration overrides server/metadata when ExoPlayer duration is TIME_UNSET
        assertEquals(
            205_000L,
            PlaybackSeekSupport.resolveEffectiveDurationMs(
                playerDurationMs = C.TIME_UNSET,
                media = untaggedCloud.copy(durationMs = 190_000L),
                resolvedDetails = detailsWithTime,
                probedDurationMs = 205_000L
            )
        )

        // 3. Server-reported /song/url/v1 time (ms) used when ExoPlayer & probe unavailable
        assertEquals(
            215_000L,
            PlaybackSeekSupport.resolveEffectiveDurationMs(
                playerDurationMs = C.TIME_UNSET,
                media = untaggedCloud,
                resolvedDetails = detailsWithTime
            )
        )

        // 4. Media metadata duration used when server time absent
        assertEquals(
            190_000L,
            PlaybackSeekSupport.resolveEffectiveDurationMs(
                playerDurationMs = C.TIME_UNSET,
                media = untaggedCloud.copy(durationMs = 190_000L),
                resolvedDetails = detailsSizeBitrateOnly
            )
        )

        // 5. Fallback size/bitrate estimation when all explicit durations are 0/null
        // 8,000,000 bytes * 8000 / 320,000 bps = 200,000 ms
        assertEquals(
            200_000L,
            PlaybackSeekSupport.resolveEffectiveDurationMs(
                playerDurationMs = C.TIME_UNSET,
                media = untaggedCloud,
                resolvedDetails = detailsSizeBitrateOnly
            )
        )

        // 6. Local AudioFormatInfo size/bitrate fallback when media & details have no duration
        assertEquals(
            160_000L,
            PlaybackSeekSupport.resolveEffectiveDurationMs(
                playerDurationMs = C.TIME_UNSET,
                media = untaggedCloud,
                audioFormatInfo = AudioFormatInfo(bitrateKbps = 250, fileSizeBytes = 5_000_000L)
            )
        )
    }

    @Test
    fun clampsSeekTargetsAndMapsMimeTypesCorrectly() {
        assertEquals(120_000L, PlaybackSeekSupport.clampSeekTargetMs(120_000L, 200_000L, 200_000L))
        assertEquals(200_000L, PlaybackSeekSupport.clampSeekTargetMs(250_000L, 200_000L, 200_000L))
        assertEquals(0L, PlaybackSeekSupport.clampSeekTargetMs(-500L, C.TIME_UNSET, 200_000L))
        // When ExoPlayer duration is TIME_UNSET, leave 500ms safety margin below estimated duration
        assertEquals(199_500L, PlaybackSeekSupport.clampSeekTargetMs(200_000L, C.TIME_UNSET, 200_000L))

        assertEquals("audio/aac", PlaybackSeekSupport.mimeTypeForFormat("AAC"))
        assertEquals("audio/mpeg", PlaybackSeekSupport.mimeTypeForFormat("mp3"))
        assertEquals("audio/flac", PlaybackSeekSupport.mimeTypeForFormat("flac"))
        assertNull(PlaybackSeekSupport.mimeTypeForFormat("unknown_fmt"))
    }

    @Test
    fun excludesUnmatchedCloudTracksFromOfficialQualityAndScrobbleSongIds() {
        val unmatched = PlayableMedia.Online(
            id = "50002",
            title = "Private Demo",
            artist = "未知歌手",
            album = "",
            isCloudDrive = true,
            isCloudUnmatched = true,
            cloudFileId = 50002L
        )
        val matched = PlayableMedia.Online(
            id = "186016",
            title = "晴天",
            artist = "周杰伦",
            album = "叶惠美",
            isCloudDrive = true,
            isCloudUnmatched = false,
            cloudFileId = 50001L
        )

        assertNull(AudioQualityClassifier.extractValidNcmSongId(unmatched, PlaylistSourceType.ONLINE))
        assertEquals("186016", AudioQualityClassifier.extractValidNcmSongId(matched, PlaylistSourceType.ONLINE))

        assertNull(NeteasePlayHistoryReporter.resolveNeteaseSongId(unmatched, PlaylistSourceType.ONLINE))
        assertEquals(186016L, NeteasePlayHistoryReporter.resolveNeteaseSongId(matched, PlaylistSourceType.ONLINE))
    }

    private fun extractSeekMap(
        factory: DefaultExtractorsFactory,
        bytes: ByteArray,
        reportedLength: Long
    ): SeekMap? {
        val extractors = factory.createExtractors(Uri.parse("https://example.com/track.aac"), emptyMap())
        val adtsExtractor = extractors.first()
        assertTrue(
            "Expected AdtsExtractor first for .aac URI, got ${adtsExtractor::class.java.simpleName}",
            adtsExtractor is androidx.media3.extractor.ts.AdtsExtractor
        )
        var capturedSeekMap: SeekMap? = null
        adtsExtractor.init(object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = DiscardingTrackOutput()
            override fun endTracks() {}
            override fun seekMap(seekMap: SeekMap) {
                capturedSeekMap = seekMap
            }
        })

        val dataSource = ByteArrayDataSource(bytes)
        dataSource.open(DataSpec(Uri.EMPTY))
        try {
            val input = DefaultExtractorInput(dataSource, 0L, reportedLength)
            val positionHolder = PositionHolder()
            var reads = 0
            while (capturedSeekMap == null && reads < 16) {
                val res = adtsExtractor.read(input, positionHolder)
                if (res == Extractor.RESULT_END_OF_INPUT) break
                reads++
            }
        } finally {
            dataSource.close()
            adtsExtractor.release()
        }
        return capturedSeekMap
    }

    private fun buildSyntheticAdts48kHzStereo(frameCount: Int, frameSize: Int): ByteArray {
        val out = ByteArray(frameCount * frameSize)
        val b0 = 0xFF.toByte()
        val b1 = 0xF1.toByte() // MPEG-4, layer 0, no CRC
        val b2 = 0x4C.toByte() // AAC-LC (profile=1), 48kHz (sfIdx=3), chan[2]=0
        val b3 = (0x80 or ((frameSize shr 11) and 0x03)).toByte() // stereo (chan=2) + frameSize[12:11]
        val b4 = ((frameSize shr 3) and 0xFF).toByte() // frameSize[10:3]
        val b5 = (((frameSize and 0x07) shl 5) or 0x1F).toByte() // frameSize[2:0] + bufferFullness high
        val b6 = 0xFC.toByte() // bufferFullness low + 0 extra raw data blocks
        for (i in 0 until frameCount) {
            val base = i * frameSize
            out[base] = b0
            out[base + 1] = b1
            out[base + 2] = b2
            out[base + 3] = b3
            out[base + 4] = b4
            out[base + 5] = b5
            out[base + 6] = b6
        }
        return out
    }
}
