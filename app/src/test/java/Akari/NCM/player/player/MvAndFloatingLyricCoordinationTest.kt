package Akari.NCM.player.player

import Akari.NCM.player.player.floating.computeFloatingLyricWindowFlags
import Akari.NCM.player.player.floating.shouldShowFloatingLyricOverlay
import Akari.NCM.player.ui.floating.resolveCompactVisibleLayers
import Akari.NCM.player.ui.mv.MvEngineCoordinator
import Akari.NCM.player.ui.mv.computeMvGestureSeekTargetMs
import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
