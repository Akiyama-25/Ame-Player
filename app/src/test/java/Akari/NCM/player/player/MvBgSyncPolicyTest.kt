package Akari.NCM.player.player

import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaylistSourceType
import Akari.NCM.player.player.video.BgSyncAction
import Akari.NCM.player.player.video.DynamicBgSourceType
import Akari.NCM.player.player.video.MvBgSyncPolicy
import Akari.NCM.player.player.video.PlayerVisualMode
import Akari.NCM.player.player.video.resolveDynamicBgTrackTarget
import Akari.NCM.player.player.video.resolvePlayerVisualMode
import Akari.NCM.player.player.video.shouldShowTopCanvasToggle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MvBgSyncPolicyTest {

    @Test
    fun dynamicCover_neverForcesTimelineSync() {
        assertFalse(MvBgSyncPolicy.isSyncEligible(DynamicBgSourceType.DYNAMIC_COVER, 8_000L, 210_000L))
        val action = MvBgSyncPolicy.computeBgSyncAction(
            sourceType = DynamicBgSourceType.DYNAMIC_COVER,
            songPositionMs = 50_000L,
            videoPositionMs = 2_000L,
            songDurationMs = 210_000L,
            videoDurationMs = 8_000L
        )
        assertEquals(BgSyncAction.NoOp, action)
    }

    @Test
    fun officialMv_within20sDurationDiff_appliesHardSeekSpeedAdjustAndRestore() {
        assertTrue(MvBgSyncPolicy.isSyncEligible(DynamicBgSourceType.OFFICIAL_MV, 215_000L, 200_000L))

        // Drift > 2000ms → hard seek
        val hardSeek = MvBgSyncPolicy.computeBgSyncAction(
            sourceType = DynamicBgSourceType.OFFICIAL_MV,
            songPositionMs = 60_000L,
            videoPositionMs = 55_000L,
            songDurationMs = 200_000L,
            videoDurationMs = 215_000L
        )
        assertEquals(BgSyncAction.SeekTo(60_000L), hardSeek)

        // Video behind by 800ms → catch up 1.05x
        val catchUp = MvBgSyncPolicy.computeBgSyncAction(
            sourceType = DynamicBgSourceType.OFFICIAL_MV,
            songPositionMs = 60_800L,
            videoPositionMs = 60_000L,
            songDurationMs = 200_000L,
            videoDurationMs = 215_000L,
            currentVideoSpeed = 1.0f
        )
        assertEquals(BgSyncAction.AdjustSpeed(MvBgSyncPolicy.CATCH_UP_SPEED), catchUp)

        // Video ahead by 700ms → slow down 0.95x
        val slowDown = MvBgSyncPolicy.computeBgSyncAction(
            sourceType = DynamicBgSourceType.OFFICIAL_MV,
            songPositionMs = 60_000L,
            videoPositionMs = 60_700L,
            songDurationMs = 200_000L,
            videoDurationMs = 215_000L,
            currentVideoSpeed = 1.0f
        )
        assertEquals(BgSyncAction.AdjustSpeed(MvBgSyncPolicy.SLOW_DOWN_SPEED), slowDown)

        // Drift <= 100ms while speed != 1.0f → restore 1.0f
        val restore = MvBgSyncPolicy.computeBgSyncAction(
            sourceType = DynamicBgSourceType.OFFICIAL_MV,
            songPositionMs = 60_050L,
            videoPositionMs = 60_000L,
            songDurationMs = 200_000L,
            videoDurationMs = 215_000L,
            currentVideoSpeed = 1.05f
        )
        assertEquals(BgSyncAction.RestoreNormalSpeed, restore)
    }

    @Test
    fun officialMv_exceeding20sDurationDiff_skipsSyncAndRestoresSpeed() {
        assertFalse(MvBgSyncPolicy.isSyncEligible(DynamicBgSourceType.OFFICIAL_MV, 260_000L, 200_000L))
        val action = MvBgSyncPolicy.computeBgSyncAction(
            sourceType = DynamicBgSourceType.OFFICIAL_MV,
            songPositionMs = 120_000L,
            videoPositionMs = 10_000L,
            songDurationMs = 200_000L,
            videoDurationMs = 260_000L,
            currentVideoSpeed = 1.05f
        )
        assertEquals(BgSyncAction.RestoreNormalSpeed, action)
    }

    @Test
    fun resolveDynamicBgTrackTarget_supportsOnlineAndDownloadedCloudLocalNcmTracks() {
        val onlineWithMv = PlayableMedia.Online(
            id = "2013921197",
            title = "テレパス",
            artist = "ヨルシカ",
            album = "テレパス",
            coverUrl = null,
            durationMs = 303_000L,
            mvId = 14635061L
        )
        val onlineTarget = resolveDynamicBgTrackTarget(onlineWithMv, PlaylistSourceType.ONLINE)
        assertEquals("2013921197", onlineTarget?.songId)
        assertEquals(14635061L, onlineTarget?.knownMvId)

        val downloadedCloudTrack = PlayableMedia.LocalNcm(
            id = "2013921197",
            title = "テレパス",
            artist = "ヨルシカ",
            album = "テレパス",
            coverUrl = null,
            durationMs = 303_000L,
            uri = "file:///storage/emulated/0/Music/telepath.flac",
            isNcm = false,
            hasEmbeddedNcmMetadata = false
        )
        val downloadedTarget = resolveDynamicBgTrackTarget(downloadedCloudTrack, PlaylistSourceType.ONLINE)
        assertEquals("2013921197", downloadedTarget?.songId)
        assertEquals(0L, downloadedTarget?.knownMvId)

        val plainLocalUri = "content://media/external/audio/media/42"
        val plainLocalTrack = PlayableMedia.LocalNcm(
            id = plainLocalUri.hashCode().toString(),
            title = "Local Demo",
            artist = "Unknown",
            album = "",
            coverUrl = null,
            durationMs = 180_000L,
            uri = plainLocalUri,
            isNcm = false,
            hasEmbeddedNcmMetadata = false
        )
        assertNull(resolveDynamicBgTrackTarget(plainLocalTrack, PlaylistSourceType.LOCAL))

        val fallbackTarget = resolveDynamicBgTrackTarget(
            media = plainLocalTrack,
            playlistSourceType = PlaylistSourceType.LOCAL,
            fallbackSongId = "2013921197"
        )
        assertEquals("2013921197", fallbackTarget?.songId)
    }

    @Test
    fun resolvePlayerVisualMode_enforcesSingleDecoderPriorityAndCanvasFirstFrameGuard() {
        // Inline MV takes priority over Canvas when an official MV is available
        assertEquals(
            PlayerVisualMode.INLINE_MV,
            resolvePlayerVisualMode(
                isInlineMvRequested = true,
                hasActiveMv = true,
                isDynamicVideoModeEnabled = true,
                isCanvasFirstFrameRendered = true,
                isLyricsExpanded = false
            )
        )

        // Inline MV request without an active MV falls back to Canvas if ready, or Audio Cover otherwise
        assertEquals(
            PlayerVisualMode.CANVAS,
            resolvePlayerVisualMode(
                isInlineMvRequested = true,
                hasActiveMv = false,
                isDynamicVideoModeEnabled = true,
                isCanvasFirstFrameRendered = true,
                isLyricsExpanded = false
            )
        )
        assertEquals(
            PlayerVisualMode.AUDIO_COVER,
            resolvePlayerVisualMode(
                isInlineMvRequested = true,
                hasActiveMv = false,
                isDynamicVideoModeEnabled = false,
                isCanvasFirstFrameRendered = false,
                isLyricsExpanded = false
            )
        )

        // Canvas requires dynamic mode ON, first frame rendered, and lyrics collapsed
        assertEquals(
            PlayerVisualMode.AUDIO_COVER,
            resolvePlayerVisualMode(
                isInlineMvRequested = false,
                hasActiveMv = true,
                isDynamicVideoModeEnabled = true,
                isCanvasFirstFrameRendered = false,
                isLyricsExpanded = false
            )
        )
        assertEquals(
            PlayerVisualMode.AUDIO_COVER,
            resolvePlayerVisualMode(
                isInlineMvRequested = false,
                hasActiveMv = true,
                isDynamicVideoModeEnabled = true,
                isCanvasFirstFrameRendered = true,
                isLyricsExpanded = true
            )
        )
        assertEquals(
            PlayerVisualMode.CANVAS,
            resolvePlayerVisualMode(
                isInlineMvRequested = false,
                hasActiveMv = true,
                isDynamicVideoModeEnabled = true,
                isCanvasFirstFrameRendered = true,
                isLyricsExpanded = false,
                dynamicBgSourceType = DynamicBgSourceType.DYNAMIC_COVER
            )
        )
        // 16:9 Official MV must NEVER impersonate Canvas or hide the 1:1 album cover
        assertEquals(
            PlayerVisualMode.AUDIO_COVER,
            resolvePlayerVisualMode(
                isInlineMvRequested = false,
                hasActiveMv = true,
                isDynamicVideoModeEnabled = true,
                isCanvasFirstFrameRendered = true,
                isLyricsExpanded = false,
                dynamicBgSourceType = DynamicBgSourceType.OFFICIAL_MV
            )
        )
    }

    @Test
    fun shouldShowTopCanvasToggle_onlyVisibleWhenAssetExistsAndNotInLyricsOrInlineMv() {
        assertTrue(
            shouldShowTopCanvasToggle(
                isLyricsMode = false,
                isLyricCopyMode = false,
                isInlineMvVisual = false,
                hasCanvasAsset = true
            )
        )
        assertFalse(
            shouldShowTopCanvasToggle(
                isLyricsMode = false,
                isLyricCopyMode = false,
                isInlineMvVisual = false,
                hasCanvasAsset = false
            )
        )
        assertFalse(
            shouldShowTopCanvasToggle(
                isLyricsMode = true,
                isLyricCopyMode = false,
                isInlineMvVisual = false,
                hasCanvasAsset = true
            )
        )
        assertFalse(
            shouldShowTopCanvasToggle(
                isLyricsMode = false,
                isLyricCopyMode = true,
                isInlineMvVisual = false,
                hasCanvasAsset = true
            )
        )
        assertFalse(
            shouldShowTopCanvasToggle(
                isLyricsMode = false,
                isLyricCopyMode = false,
                isInlineMvVisual = true,
                hasCanvasAsset = true
            )
        )
    }

    @Test
    fun officialMv_initialToggleOnSync_snapsImmediatelyAbove250msDrift() {
        // Repro: user toggles MV ON near 0:00; after stream fetch + buffering, audio is at 1,200ms while video is at 0ms
        val snapBehind = MvBgSyncPolicy.computeBgSyncAction(
            sourceType = DynamicBgSourceType.OFFICIAL_MV,
            songPositionMs = 1_200L,
            videoPositionMs = 0L,
            songDurationMs = 199_000L,
            videoDurationMs = 200_000L,
            currentVideoSpeed = 1.0f,
            hardSeekThresholdMs = MvBgSyncPolicy.INITIAL_SYNC_SEEK_THRESHOLD_MS
        )
        assertEquals(BgSyncAction.SeekTo(1_200L), snapBehind)

        // Default continuous-playback threshold (2000ms) keeps using gentle speed adjustment for 1,200ms drift
        val steadyCatchUp = MvBgSyncPolicy.computeBgSyncAction(
            sourceType = DynamicBgSourceType.OFFICIAL_MV,
            songPositionMs = 1_200L,
            videoPositionMs = 0L,
            songDurationMs = 199_000L,
            videoDurationMs = 200_000L,
            currentVideoSpeed = 1.0f
        )
        assertEquals(BgSyncAction.AdjustSpeed(MvBgSyncPolicy.CATCH_UP_SPEED), steadyCatchUp)

        // Video ahead by 500ms on toggle-on snaps back to live audio position
        val snapAhead = MvBgSyncPolicy.computeBgSyncAction(
            sourceType = DynamicBgSourceType.OFFICIAL_MV,
            songPositionMs = 18_000L,
            videoPositionMs = 18_500L,
            songDurationMs = 199_000L,
            videoDurationMs = 200_000L,
            currentVideoSpeed = 1.0f,
            hardSeekThresholdMs = MvBgSyncPolicy.INITIAL_SYNC_SEEK_THRESHOLD_MS
        )
        assertEquals(BgSyncAction.SeekTo(18_000L), snapAhead)

        // Within 250ms initial tolerance -> NoOp (and restores speed if non-1.0f)
        val aligned = MvBgSyncPolicy.computeBgSyncAction(
            sourceType = DynamicBgSourceType.OFFICIAL_MV,
            songPositionMs = 18_200L,
            videoPositionMs = 18_000L,
            songDurationMs = 199_000L,
            videoDurationMs = 200_000L,
            currentVideoSpeed = 1.0f,
            hardSeekThresholdMs = MvBgSyncPolicy.INITIAL_SYNC_SEEK_THRESHOLD_MS
        )
        assertEquals(BgSyncAction.NoOp, aligned)

        // Story MV (>20s duration diff) must still skip hard seek even on initial toggle-on
        val longStoryMv = MvBgSyncPolicy.computeBgSyncAction(
            sourceType = DynamicBgSourceType.OFFICIAL_MV,
            songPositionMs = 18_000L,
            videoPositionMs = 0L,
            songDurationMs = 200_000L,
            videoDurationMs = 260_000L,
            currentVideoSpeed = 1.0f,
            hardSeekThresholdMs = MvBgSyncPolicy.INITIAL_SYNC_SEEK_THRESHOLD_MS
        )
        assertEquals(BgSyncAction.NoOp, longStoryMv)
    }
}
