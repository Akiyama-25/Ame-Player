package Akari.NCM.player.player

import Akari.NCM.player.core.loudness.LoudnessData
import Akari.NCM.player.core.loudness.LoudnessSource
import Akari.NCM.player.player.floating.computeFloatingLyricWindowFlags
import Akari.NCM.player.player.floating.shouldShowFloatingLyricOverlay
import Akari.NCM.player.ui.floating.resolveCompactVisibleLayers
import Akari.NCM.player.ui.mv.MvEngineCoordinator
import Akari.NCM.player.ui.mv.computeMvGestureSeekTargetMs
import Akari.NCM.player.ui.mv.computeMvLoudnessState
import Akari.NCM.player.ui.mv.selectMvLoudnessProbeResolution
import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MvAndFloatingLyricCoordinationTest {

    @Test
    fun mvCoordinator_pausesPlayingAudioSuppressesOverlaysAndResumesOnExit() {
        var musicPlaying = true
        var pauseCalls = 0
        var resumeCalls = 0
        var floatingSuppressed = false
        var dynamicBgSuppressed = false
        var autoResume = true

        val coordinator = MvEngineCoordinator(
            isMusicPlayingProvider = { musicPlaying },
            pauseMusic = { pauseCalls++; musicPlaying = false },
            resumeMusic = { resumeCalls++; musicPlaying = true },
            setFloatingLyricSuppressed = { floatingSuppressed = it },
            setDynamicBgSuppressed = { dynamicBgSuppressed = it },
            shouldAutoResumeMusicOnExit = { autoResume }
        )

        coordinator.onEnterMv()
        assertEquals(1, pauseCalls)
        assertTrue(floatingSuppressed)
        assertTrue(dynamicBgSuppressed)

        coordinator.onExitMv()
        assertFalse(floatingSuppressed)
        assertFalse(dynamicBgSuppressed)
        assertEquals(1, resumeCalls)
        assertTrue(musicPlaying)

        // When auto-resume is disabled, exiting MV should not resume music
        autoResume = false
        coordinator.onEnterMv()
        coordinator.onExitMv()
        assertEquals(1, resumeCalls)
    }

    @Test
    fun compactFloatingLyricLayers_adaptGracefullyByHeight() {
        val singleLine = resolveCompactVisibleLayers(
            compactHeightDp = 56f,
            showRomajiPref = true,
            showTranslationPref = true,
            hasRomaji = true,
            hasTranslation = true
        )
        assertFalse(singleLine.showRomajiLayer)
        assertTrue(singleLine.showMainLayer)
        assertFalse(singleLine.showTranslationLayer)

        val twoLine = resolveCompactVisibleLayers(
            compactHeightDp = 90f,
            showRomajiPref = true,
            showTranslationPref = true,
            hasRomaji = true,
            hasTranslation = true
        )
        assertFalse(twoLine.showRomajiLayer)
        assertTrue(twoLine.showMainLayer)
        assertTrue(twoLine.showTranslationLayer)

        val threeLine = resolveCompactVisibleLayers(
            compactHeightDp = 120f,
            showRomajiPref = true,
            showTranslationPref = true,
            hasRomaji = true,
            hasTranslation = true
        )
        assertTrue(threeLine.showRomajiLayer)
        assertTrue(threeLine.showMainLayer)
        assertTrue(threeLine.showTranslationLayer)
    }

    @Test
    fun floatingLyricFlagsAndVisibility_respectLockMvAvoidanceAndScreenState() {
        val unlockedFlags = computeFloatingLyricWindowFlags(isLocked = false)
        val lockedFlags = computeFloatingLyricWindowFlags(isLocked = true)
        assertEquals(0, unlockedFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertTrue((lockedFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)

        assertTrue(
            shouldShowFloatingLyricOverlay(
                enabled = true,
                hasOverlayPermission = true,
                isScreenInteractive = true,
                isSuppressedByMv = false,
                isInPlayerScreen = false,
                autoHideInPlayerScreen = true,
                isHiddenByPauseTimeout = false
            )
        )
        assertFalse(
            shouldShowFloatingLyricOverlay(
                enabled = true,
                hasOverlayPermission = true,
                isScreenInteractive = true,
                isSuppressedByMv = true,
                isInPlayerScreen = false,
                autoHideInPlayerScreen = true,
                isHiddenByPauseTimeout = false
            )
        )
        assertFalse(
            shouldShowFloatingLyricOverlay(
                enabled = true,
                hasOverlayPermission = true,
                isScreenInteractive = true,
                isSuppressedByMv = false,
                isInPlayerScreen = true,
                autoHideInPlayerScreen = true,
                isHiddenByPauseTimeout = false
            )
        )
        assertFalse(
            shouldShowFloatingLyricOverlay(
                enabled = true,
                hasOverlayPermission = true,
                isScreenInteractive = false,
                isSuppressedByMv = false,
                isInPlayerScreen = false,
                autoHideInPlayerScreen = true,
                isHiddenByPauseTimeout = false
            )
        )
    }

    @Test
    fun mvGestureSeekTarget_computesAndClampsSeekOffsetCorrectly() {
        // Full width drag = +90s; half width right from 10s = 55s
        assertEquals(
            55_000L,
            computeMvGestureSeekTargetMs(
                startPositionMs = 10_000L,
                durationMs = 303_000L,
                dragDeltaX = 500f,
                containerWidthPx = 1000
            )
        )
        // Dragging past beginning clamps to 0
        assertEquals(
            0L,
            computeMvGestureSeekTargetMs(
                startPositionMs = 5_000L,
                durationMs = 303_000L,
                dragDeltaX = -300f,
                containerWidthPx = 1000
            )
        )
        // Dragging past end clamps to durationMs
        assertEquals(
            303_000L,
            computeMvGestureSeekTargetMs(
                startPositionMs = 280_000L,
                durationMs = 303_000L,
                dragDeltaX = 600f,
                containerWidthPx = 1000
            )
        )
        // Unknown duration returns 0
        assertEquals(
            0L,
            computeMvGestureSeekTargetMs(
                startPositionMs = 10_000L,
                durationMs = 0L,
                dragDeltaX = 200f,
                containerWidthPx = 1000
            )
        )
    }

    @Test
    fun mvLoudnessProbeResolution_prefersLightweight480pWhenHigherResolutionSelected() {
        assertEquals(480, selectMvLoudnessProbeResolution(1080, listOf(1080, 720, 480, 240)))
        assertEquals(720, selectMvLoudnessProbeResolution(1080, listOf(1080, 720)))
        assertEquals(240, selectMvLoudnessProbeResolution(1080, listOf(240)))
        assertEquals(480, selectMvLoudnessProbeResolution(480, listOf(1080, 720, 480, 240)))
        assertEquals(240, selectMvLoudnessProbeResolution(240, listOf(1080, 720, 480, 240)))
    }

    @Test
    fun computeMvLoudnessState_followsMusicTargetLufsAndRespectsFlags() {
        val measured = LoudnessData(
            integratedLufs = -9.0f,
            truePeak = 0.95f,
            source = LoudnessSource.SPARSE_RANGE_SCAN
        )
        val activeState = computeMvLoudnessState(
            enabled = true,
            targetLufs = -14.0f,
            peakLimitEnabled = true,
            negativeGainOnly = false,
            loudness = measured,
            title = "テレパス"
        )
        assertTrue(activeState.isEnabled)
        assertEquals(-14.0f, activeState.targetLufs, 0.01f)
        assertEquals(-9.0f, activeState.sourceLoudnessLufs ?: 0f, 0.01f)
        assertEquals(-5.0f, activeState.appliedGainDb, 0.05f)
        assertEquals(LoudnessSource.SPARSE_RANGE_SCAN, activeState.source)

        val quietTrack = LoudnessData(
            integratedLufs = -20.0f,
            truePeak = 0.5f,
            source = LoudnessSource.SPARSE_RANGE_SCAN
        )
        val negativeOnlyState = computeMvLoudnessState(
            enabled = true,
            targetLufs = -14.0f,
            peakLimitEnabled = true,
            negativeGainOnly = true,
            loudness = quietTrack,
            title = "Quiet MV"
        )
        assertEquals(0.0f, negativeOnlyState.appliedGainDb, 0.01f)

        val disabledState = computeMvLoudnessState(
            enabled = false,
            targetLufs = -16.0f,
            peakLimitEnabled = true,
            negativeGainOnly = false,
            loudness = measured,
            title = "テレパス"
        )
        assertFalse(disabledState.isEnabled)
        assertNull(disabledState.sourceLoudnessLufs)
        assertEquals(0.0f, disabledState.appliedGainDb, 0.01f)
    }
}
