package Akari.NCM.player.data

import Akari.NCM.player.core.MvResolution
import Akari.NCM.player.core.PlayableMedia
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MvResolutionAndPrefsTest {

    private lateinit var context: Context
    private lateinit var sessionManager: UserSessionManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("ncm_user_session", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("ame_theme_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        ThemePrefs.init(context)
        sessionManager = UserSessionManager(context)
    }

    @Test
    fun resolveBestAvailable_fallsBackDownwardOrLowestHigher() {
        assertEquals(1080, MvResolution.resolveBestAvailable(MvResolution.P1080, listOf(1080, 720, 480, 240)))
        assertEquals(720, MvResolution.resolveBestAvailable(MvResolution.P1080, listOf(720, 480, 240)))
        assertEquals(480, MvResolution.resolveBestAvailable(MvResolution.P720, listOf(1080, 480, 240)))
        assertEquals(720, MvResolution.resolveBestAvailable(MvResolution.P240, listOf(1080, 720)))
        assertEquals(480, MvResolution.resolveBestAvailable(MvResolution.P480, emptyList()))
    }

    @Test
    fun mvResolution_unifiedAndNetworkIsolation_workIndependently() {
        assertEquals(MvResolution.P1080, sessionManager.getActiveMvResolution(isWifi = true))
        assertEquals(MvResolution.P1080, sessionManager.getActiveMvResolution(isWifi = false))

        sessionManager.saveMvResolution(MvResolution.P480)
        assertEquals(MvResolution.P480, sessionManager.getActiveMvResolution(isWifi = true))
        assertEquals(MvResolution.P480, sessionManager.getActiveMvResolution(isWifi = false))

        sessionManager.setMvNetworkResolutionIsolationEnabled(true)
        sessionManager.saveMvWifiResolution(MvResolution.P1080)
        sessionManager.saveMvCellularResolution(MvResolution.P240)
        assertEquals(MvResolution.P1080, sessionManager.getActiveMvResolution(isWifi = true))
        assertEquals(MvResolution.P240, sessionManager.getActiveMvResolution(isWifi = false))
    }

    @Test
    fun dynamicBgResolution_followsMvWhenUnseparated_andOverridesWhenSeparated() {
        sessionManager.saveMvResolution(MvResolution.P1080)
        assertFalse(sessionManager.isBgVideoResolutionSeparated())
        assertEquals(MvResolution.P1080, sessionManager.getActiveDynamicBgResolution(isWifi = true))

        sessionManager.setBgVideoResolutionSeparated(true)
        sessionManager.saveBgVideoResolution(MvResolution.P480)
        assertEquals(MvResolution.P480, sessionManager.getActiveDynamicBgResolution(isWifi = true))
        assertEquals(MvResolution.P480, sessionManager.getActiveDynamicBgResolution(isWifi = false))

        sessionManager.setMvNetworkResolutionIsolationEnabled(true)
        sessionManager.saveBgVideoWifiResolution(MvResolution.P720)
        sessionManager.saveBgVideoCellularResolution(MvResolution.P240)
        assertEquals(MvResolution.P720, sessionManager.getActiveDynamicBgResolution(isWifi = true))
        assertEquals(MvResolution.P240, sessionManager.getActiveDynamicBgResolution(isWifi = false))
    }

    @Test
    fun playableMediaDto_backwardCompatibleWithLegacyJsonWithoutMvId() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val legacyJson = """{"id":"12345","title":"Legacy","artist":"Artist","album":"Album","isLocal":false}"""
        val decoded = json.decodeFromString<PlayableMediaDTO>(legacyJson)
        assertEquals(0L, decoded.mvId)
        val online = decoded.toPlayableMedia() as PlayableMedia.Online
        assertEquals(0L, online.mvId)

        val withMv = online.copy(mvId = 998877L)
        val roundTrip = json.decodeFromString<PlayableMediaDTO>(
            json.encodeToString(PlayableMediaDTO.fromPlayableMedia(withMv))
        )
        assertEquals(998877L, roundTrip.mvId)
        assertEquals(998877L, (roundTrip.toPlayableMedia() as PlayableMedia.Online).mvId)
    }

    @Test
    fun playerBackgroundMode_staysSyncedWithLegacyBlurBoolean() {
        ThemePrefs.playerBackgroundMode = PlayerBackgroundMode.SOLID_THEME
        assertFalse(ThemePrefs.playerBlurCoverBackground)

        ThemePrefs.playerBackgroundMode = PlayerBackgroundMode.DYNAMIC_VIDEO
        assertTrue(ThemePrefs.playerBlurCoverBackground)

        ThemePrefs.playerBlurCoverBackground = false
        assertEquals(PlayerBackgroundMode.SOLID_THEME, ThemePrefs.playerBackgroundMode)

        ThemePrefs.playerBlurCoverBackground = true
        assertEquals(PlayerBackgroundMode.BLUR_COVER, ThemePrefs.playerBackgroundMode)
    }
}
