package Akari.NCM.player.ui

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.data.ColorVariant
import Akari.NCM.player.data.ContrastLevel
import Akari.NCM.player.data.LocalFolderManager
import Akari.NCM.player.data.PlaylistManager
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.data.UsbAudioManager
import Akari.NCM.player.data.UserSessionManager
import Akari.NCM.player.player.AmePlayerEngine
import Akari.NCM.player.ui.component.AmeAdaptiveGroupCard
import Akari.NCM.player.ui.component.AmeSlider
import Akari.NCM.player.ui.component.AmeSwitch
import Akari.NCM.player.ui.component.ExpressiveAdaptiveButton
import Akari.NCM.player.ui.component.ExpressiveButtonStyle
import Akari.NCM.player.ui.screen.MainScreen
import Akari.NCM.player.ui.screen.SettingsCategory
import Akari.NCM.player.ui.screen.SettingsScreen
import Akari.NCM.player.ui.theme.AmePlayerTheme
import Akari.NCM.player.ui.theme.LocalGlasmioEnabled
import Akari.NCM.player.ui.theme.blend
import Akari.NCM.player.ui.theme.buildAmeGlassAppearance
import Akari.NCM.player.ui.theme.buildAmeGlassColors
import Akari.NCM.player.ui.theme.buildExpressiveColorScheme
import Akari.NCM.player.ui.theme.buildPlayerExpressivePalette
import Akari.NCM.player.ui.theme.buildPlayerGlassColors
import Akari.NCM.player.ui.theme.colorToHsl
import Akari.NCM.player.ui.theme.contrastRatio
import Akari.NCM.player.ui.theme.resolveGlasmioSwitchOnTint
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import io.github.neoruaa.glasmio.core.LocalGlassColors
import kotlin.math.abs
import kotlin.math.max
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GlasmioThemeAndUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ThemePrefs.init(context)
        ThemePrefs.themeMode = ThemePrefs.THEME_LIGHT
        ThemePrefs.glasmioEnabled = false
        ThemePrefs.useMonetColors = true
        ThemePrefs.useMaterialBackground = true
        ThemePrefs.contrastLevel = ContrastLevel.STANDARD
        ThemePrefs.colorVariant = ColorVariant.EXPRESSIVE
    }

    @After
    fun tearDown() {
        ThemePrefs.themeMode = ThemePrefs.THEME_SYSTEM
        ThemePrefs.glasmioEnabled = false
        ThemePrefs.useMonetColors = true
        ThemePrefs.useMaterialBackground = true
        ThemePrefs.contrastLevel = ContrastLevel.STANDARD
        ThemePrefs.colorVariant = ColorVariant.EXPRESSIVE
    }

    @Test
    fun `buildAmeGlassColors preserves accent extraction and guarantees WCAG contrast across all modes`() {
        val seeds = listOf(
            Color(0xFF388E3C), // Green
            Color(0xFF1976D2), // Blue
            Color(0xFFFFEB3B), // Extreme bright yellow
            Color(0xFF1A237E), // Deep dark indigo
            Color(0xFFD32F2F), // Red
            Color(0xFFF5F5F5), // Near white
            Color(0xFF141414)  // Near black
        )

        for (seed in seeds) {
            for (variant in ColorVariant.entries) {
                for (contrast in ContrastLevel.entries) {
                    for (darkTheme in listOf(true, false)) {
                        for (useMaterialBg in listOf(true, false)) {
                            val scheme = buildExpressiveColorScheme(
                                seedColor = seed,
                                darkTheme = darkTheme,
                                variant = variant,
                                contrastLevel = contrast,
                                useMaterialBackground = useMaterialBg
                            )
                            val glass = buildAmeGlassColors(
                                colorScheme = scheme,
                                darkTheme = darkTheme,
                                contrastLevel = contrast
                            )
                            val effectiveGlass = blend(
                                glass.container.copy(alpha = 1f),
                                glass.groupedBackground,
                                1f - glass.container.alpha
                            )
                            val surfaces = listOf(glass.groupedBackground, glass.elevatedBackground, effectiveGlass)

                            for (surface in surfaces) {
                                val accentRatio = contrastRatio(glass.accent, surface)
                                assertTrue(
                                    "Glass accent contrast ($accentRatio) must be >= 4.45 for seed=$seed variant=$variant contrast=$contrast dark=$darkTheme matBg=$useMaterialBg",
                                    accentRatio >= 4.45f
                                )
                                val contentRatio = contrastRatio(glass.content, surface)
                                assertTrue(
                                    "Glass primary content contrast ($contentRatio) must be >= 6.9",
                                    contentRatio >= 6.9f
                                )
                                val secondaryRatio = contrastRatio(glass.secondaryContent, surface)
                                assertTrue(
                                    "Glass secondary content contrast ($secondaryRatio) must be >= 4.45",
                                    secondaryRatio >= 4.45f
                                )
                                val destructiveRatio = contrastRatio(glass.destructive, surface)
                                assertTrue(
                                    "Glass destructive contrast ($destructiveRatio) must be >= 4.45",
                                    destructiveRatio >= 4.45f
                                )
                            }

                            val prominentBgRatio = contrastRatio(glass.prominentContainer, glass.groupedBackground)
                            assertTrue(
                                "Prominent container separation ($prominentBgRatio) must be >= 2.95",
                                prominentBgRatio >= 2.95f
                            )
                            val prominentFgRatio = max(
                                contrastRatio(Color.White, glass.prominentContainer),
                                contrastRatio(Color.Black, glass.prominentContainer)
                            )
                            assertTrue(
                                "Prominent container foreground contrast ($prominentFgRatio) must be >= 4.45",
                                prominentFgRatio >= 4.45f
                            )
                            assertTrue(
                                "Subtle glass stroke must stay visible on pure white/black backgrounds",
                                glass.subtleStroke.alpha >= 0.20f
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `buildPlayerGlassColors guarantees readability across diverse album cover palettes`() {
        val coverSeeds = listOf(
            Color(0xFFE91E63),
            Color(0xFF00BCD4),
            Color(0xFFFFEE58),
            Color(0xFF2E7D32),
            Color(0xFFFAFAFA),
            Color(0xFF101010)
        )

        for (seed in coverSeeds) {
            for (blurCover in listOf(true, false)) {
                for (darkTheme in listOf(true, false)) {
                    for (contrast in ContrastLevel.entries) {
                        val palette = buildPlayerExpressivePalette(
                            coverSeedColor = seed,
                            coverAverageColor = seed,
                            darkTheme = darkTheme,
                            variant = ColorVariant.EXPRESSIVE,
                            contrastLevel = contrast,
                            blurCoverBackground = blurCover,
                            useMaterialBackground = true
                        )
                        val glass = buildPlayerGlassColors(palette = palette, contrastLevel = contrast)
                        val surfaces = listOf(palette.effectiveBackgroundColor, palette.cardSurfaceColor)

                        for (surface in surfaces) {
                            assertTrue(
                                "Player glass accent contrast must be >= 4.45",
                                contrastRatio(glass.accent, surface) >= 4.45f
                            )
                            val maxPossibleContent = max(
                                contrastRatio(Color.White, surface),
                                contrastRatio(Color.Black, surface)
                            )
                            val expectedContentMin = minOf(6.9f, maxPossibleContent - 0.05f)
                            val contentRatio = contrastRatio(glass.content, surface)
                            assertTrue(
                                "Player glass content contrast ($contentRatio) must be >= 4.45 and near optimal ($expectedContentMin)",
                                contentRatio >= 4.45f && contentRatio >= expectedContentMin
                            )
                            assertTrue(
                                "Player glass secondary content contrast must be >= 4.45",
                                contrastRatio(glass.secondaryContent, surface) >= 4.45f
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `resolveGlasmioSwitchOnTint preserves hue while staying visible against thumb and background`() {
        val accents = listOf(
            Color(0xFF1976D2), // Blue
            Color(0xFF388E3C), // Green
            Color(0xFFFFEB3B), // Bright Yellow
            Color(0xFFD32F2F), // Red
            Color(0xFF9C27B0), // Purple
            Color(0xFF808080)  // Monochrome gray
        )
        val backgrounds = listOf(
            Color.Black to true,
            Color(0xFF1C1C1E) to true,
            Color.White to false,
            Color(0xFFF2F2F7) to false
        )

        for (accent in accents) {
            val srcHsl = colorToHsl(accent)
            for ((bg, isDark) in backgrounds) {
                val resolved = resolveGlasmioSwitchOnTint(
                    accentColor = accent,
                    isDark = isDark,
                    background = bg
                )
                val thumbContrast = contrastRatio(Color.White, resolved)
                val bgContrast = contrastRatio(resolved, bg)
                assertTrue(
                    "Switch white thumb contrast ($thumbContrast) should be >= 2.6 for accent=$accent bg=$bg",
                    thumbContrast >= 2.6f
                )
                assertTrue(
                    "Switch track vs background contrast ($bgContrast) should be >= 2.2 for accent=$accent bg=$bg",
                    bgContrast >= 2.2f
                )
                if (srcHsl.s >= 10f) {
                    val dstHsl = colorToHsl(resolved)
                    val hueDelta = minOf(abs(dstHsl.h - srcHsl.h), 360f - abs(dstHsl.h - srcHsl.h))
                    assertTrue(
                        "Switch onTint should keep existing accent hue (delta=$hueDelta)",
                        hueDelta <= 12f
                    )
                }
            }
        }
    }

    @Test
    fun `buildAmeGlassAppearance scales diffusion with contrast level`() {
        val standard = buildAmeGlassAppearance(ContrastLevel.STANDARD)
        val medium = buildAmeGlassAppearance(ContrastLevel.MEDIUM)
        val high = buildAmeGlassAppearance(ContrastLevel.HIGH)

        assertTrue(standard.liquidGlassEnabled)
        assertTrue(standard.glassDiffusion < medium.glassDiffusion)
        assertTrue(medium.glassDiffusion < high.glassDiffusion)
    }

    @Test
    fun `ThemePrefs glasmioEnabled defaults to false and persists changes`() {
        assertFalse(ThemePrefs.glasmioEnabled)
        assertFalse(ThemePrefs.glasmioEnabledFlow.value)

        ThemePrefs.glasmioEnabled = true
        assertTrue(ThemePrefs.glasmioEnabled)
        assertTrue(ThemePrefs.glasmioEnabledFlow.value)

        ThemePrefs.init(context)
        assertTrue(ThemePrefs.glasmioEnabled)
        assertTrue(ThemePrefs.glasmioEnabledFlow.value)
    }

    @Test
    fun `AmePlayerTheme enables Glasmio host, preserves expressive motion, and follows custom accent`() {
        val customPurple = Color(0xFF7B1FA2)
        val customHsl = colorToHsl(customPurple)
        ThemePrefs.useMonetColors = false
        ThemePrefs.customAccentH = customHsl.h
        ThemePrefs.customAccentS = customHsl.s
        ThemePrefs.customAccentL = customHsl.l
        ThemePrefs.customAccentColor = customPurple.toArgb().toLong()
        ThemePrefs.glasmioEnabled = true

        var capturedGlasmioEnabled = false
        var capturedMotionScheme: MotionScheme? = null
        var capturedGlassAccent: Color? = null
        var buttonClicked = false
        var switchState = false

        composeTestRule.setContent {
            AmePlayerTheme {
                capturedGlasmioEnabled = LocalGlasmioEnabled.current
                capturedMotionScheme = MaterialTheme.motionScheme
                capturedGlassAccent = LocalGlassColors.current.accent

                var checked by remember { mutableStateOf(false) }
                var sliderVal by remember { mutableFloatStateOf(0.5f) }
                AmeAdaptiveGroupCard {
                    Column {
                        AmeSwitch(
                            checked = checked,
                            onCheckedChange = {
                                checked = it
                                switchState = it
                            },
                            modifier = Modifier.testTag("test_glasmio_switch")
                        )
                        AmeSlider(
                            value = sliderVal,
                            onValueChange = { sliderVal = it },
                            valueRange = 0f..1f,
                            steps = 4,
                            modifier = Modifier.testTag("test_glasmio_slider")
                        )
                        ExpressiveAdaptiveButton(
                            text = "确认应用",
                            onClick = { buttonClicked = true },
                            style = ExpressiveButtonStyle.FILLED,
                            testTag = "test_glasmio_btn"
                        )
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        assertTrue("LocalGlasmioEnabled must be true on API 34 when preference is enabled", capturedGlasmioEnabled)
        assertEquals(MotionScheme.expressive(), capturedMotionScheme)

        val resolvedAccent = capturedGlassAccent!!
        val accentHue = colorToHsl(resolvedAccent).h
        val hueDelta = minOf(abs(accentHue - customHsl.h), 360f - abs(accentHue - customHsl.h))
        assertTrue("Glasmio accent hue ($accentHue) should follow existing custom accent hue (${customHsl.h})", hueDelta <= 25f)

        composeTestRule.onNodeWithTag("test_glasmio_switch")
            .assertIsDisplayed()
            .assertIsOff()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()
        assertTrue("AmeSwitch click should toggle state in Glasmio mode", switchState)
        composeTestRule.onNodeWithTag("test_glasmio_switch").assertIsOn()

        composeTestRule.onNodeWithTag("test_glasmio_slider").assertIsDisplayed()
        composeTestRule.onNodeWithTag("test_glasmio_btn")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()
        assertTrue("ExpressiveAdaptiveButton click should work in Glasmio mode", buttonClicked)
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun `SettingsScreen appearance shows concise Glasmio option without description and toggles theme`() {
        val sessionManager = UserSessionManager(context)
        val ncmApi = NcmApi(sessionManager)
        val playlistManager = PlaylistManager(context)
        val localFolderManager = LocalFolderManager(context, sessionManager, playlistManager, ncmApi)

        composeTestRule.setContent {
            AmePlayerTheme {
                SettingsScreen(
                    sessionManager = sessionManager,
                    ncmApi = ncmApi,
                    localFolderManager = localFolderManager,
                    initialCategory = SettingsCategory.APPEARANCE,
                    onBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        val rowNode = composeTestRule.onNodeWithTag("setting_glasmio_enabled")
        rowNode.performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Glasmio 液态玻璃").assertIsDisplayed()

        // Must stay concise with NO subtitle/description text (only the single title)
        val rowTexts = rowNode.fetchSemanticsNode().config
            .getOrElse(SemanticsProperties.Text) { emptyList() }
            .map { it.text }
        assertEquals(listOf("Glasmio 液态玻璃"), rowTexts)

        val switchNode = composeTestRule.onNodeWithTag("switch_glasmio_enabled")
        switchNode.assertIsOff()
        assertFalse(ThemePrefs.glasmioEnabled)

        rowNode.performClick()
        composeTestRule.waitForIdle()
        assertTrue(ThemePrefs.glasmioEnabled)
        composeTestRule.onNodeWithTag("switch_glasmio_enabled").assertIsOn()

        // Now inside GlasmioCard (ContinuousRoundedRectangle Outline.Generic clip): toggle via semantics action in Robolectric
        composeTestRule.onNodeWithTag("setting_glasmio_enabled")
            .performScrollTo()
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()
        assertFalse(ThemePrefs.glasmioEnabled)
        composeTestRule.onNodeWithTag("switch_glasmio_enabled").assertIsOff()
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    fun `MainScreen with Glasmio enabled renders floating bottom navigation bar and switches tabs`() {
        ThemePrefs.glasmioEnabled = true
        val sessionManager = UserSessionManager(context)
        val ncmApi = NcmApi(sessionManager)
        val usbAudioManager = UsbAudioManager(context)
        val playerEngine = AmePlayerEngine(context, ncmApi, usbAudioManager, sessionManager)

        composeTestRule.setContent {
            AmePlayerTheme {
                MainScreen(playerEngine = playerEngine)
            }
        }
        composeTestRule.waitForIdle()

        val homeBounds = composeTestRule.onNodeWithContentDescription("用户首页").assertIsDisplayed().getUnclippedBoundsInRoot()
        val myBounds = composeTestRule.onNodeWithContentDescription("我的").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("Glasmio bottom bar Home top (${homeBounds.top}) should sit at bottom (>650dp)", homeBounds.top > 650.dp)
        assertTrue("Glasmio bottom bar Home (${homeBounds.left}) should sit left of My (${myBounds.left})", homeBounds.left < myBounds.left)

        composeTestRule.onNodeWithContentDescription("我的").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Ame User").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w700dp-h900dp")
    fun `MainScreen with Glasmio enabled renders floating navigation rail on medium screen`() {
        ThemePrefs.themeMode = ThemePrefs.THEME_DARK
        ThemePrefs.glasmioEnabled = true
        val sessionManager = UserSessionManager(context)
        val ncmApi = NcmApi(sessionManager)
        val usbAudioManager = UsbAudioManager(context)
        val playerEngine = AmePlayerEngine(context, ncmApi, usbAudioManager, sessionManager)

        composeTestRule.setContent {
            AmePlayerTheme {
                MainScreen(playerEngine = playerEngine)
            }
        }
        composeTestRule.waitForIdle()

        val homeBounds = composeTestRule.onNodeWithContentDescription("用户首页").assertIsDisplayed().getUnclippedBoundsInRoot()
        val myBounds = composeTestRule.onNodeWithContentDescription("我的").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("Glasmio nav rail Home left (${homeBounds.left}) should be on left (<100dp)", homeBounds.left < 100.dp)
        assertTrue("Glasmio nav rail Home (${homeBounds.top}) should sit above My (${myBounds.top})", homeBounds.top < myBounds.top)

        composeTestRule.onNodeWithContentDescription("我的").performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Ame User").assertIsDisplayed()
    }
}
