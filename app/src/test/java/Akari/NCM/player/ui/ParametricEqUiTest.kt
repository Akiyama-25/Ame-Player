package Akari.NCM.player.ui

import Akari.NCM.player.core.eq.AudioOutputDeviceType
import Akari.NCM.player.core.eq.EqBand
import Akari.NCM.player.core.eq.EqMode
import Akari.NCM.player.core.eq.EqOutputRouteStatus
import Akari.NCM.player.core.eq.EqState
import Akari.NCM.player.core.eq.FilterType
import Akari.NCM.player.core.eq.GraphicEqDefaults
import Akari.NCM.player.core.eq.GraphicEqPresets
import Akari.NCM.player.core.eq.HeadphoneFormFactor
import Akari.NCM.player.core.eq.ManualEqStyle
import Akari.NCM.player.core.eq.MatchCompatibility
import Akari.NCM.player.core.eq.OpraHeadphonePreset
import Akari.NCM.player.core.eq.UserEqPreset
import Akari.NCM.player.ui.component.ParametricEqCallbacks
import Akari.NCM.player.ui.component.ParametricEqContent
import Akari.NCM.player.ui.component.ParametricEqDragHandle
import Akari.NCM.player.ui.component.filterOpraCatalog
import Akari.NCM.player.ui.component.resolveParametricEqDragHandleBottomPadding
import Akari.NCM.player.ui.component.resolveParametricEqDragHandleTopPadding
import Akari.NCM.player.ui.component.resolveSheetHorizontalCutoutInset
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w420dp-h1400dp")
class ParametricEqUiTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private val presetA = OpraHeadphonePreset(
        id = "opra_hd600",
        vendor = "Sennheiser",
        model = "HD 600",
        formFactor = HeadphoneFormFactor.OVER_EAR,
        author = "oratory1990",
        targetCurve = "Harman Over-Ear 2018",
        bands = listOf(
            EqBand(FilterType.LOW_SHELF, 105.0, 4.5, 0.71, true),
            EqBand(FilterType.PEAK, 3000.0, -2.0, 2.0, true)
        ),
        originalPreampDb = -4.5
    )

    private val presetB = OpraHeadphonePreset(
        id = "opra_ie600",
        vendor = "Sennheiser",
        model = "IE 600",
        formFactor = HeadphoneFormFactor.IN_EAR,
        author = "crinacle",
        targetCurve = "Harman In-Ear 2019",
        bands = listOf(
            EqBand(FilterType.PEAK, 120.0, -1.5, 1.4, true)
        ),
        originalPreampDb = -1.5
    )

    private fun render(
        state: EqState,
        callbacks: ParametricEqCallbacks = ParametricEqCallbacks()
    ) {
        composeTestRule.setContent {
            MaterialTheme {
                ParametricEqContent(
                    eqState = state,
                    callbacks = callbacks,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    @Test
    fun header_rendersTitleOutputDeviceBadgeAndTriggersMasterWithoutBypass() {
        var enabledChangedTo: Boolean? = null

        render(
            state = EqState(
                isEnabled = false,
                effectivePreampDb = -3.2,
                activeOutputDeviceKey = "bt:wh_1000xm5",
                activeOutputDeviceName = "WH-1000XM5",
                activeOutputDeviceType = AudioOutputDeviceType.BLUETOOTH,
                outputRouteStatus = EqOutputRouteStatus.USB_EXCLUSIVE_DSP_EQ
            ),
            callbacks = ParametricEqCallbacks(
                onSetEnabled = { enabledChangedTo = it }
            )
        )

        composeTestRule.onNodeWithText("参数均衡器 (PEQ)").assertIsDisplayed()
        composeTestRule.onNodeWithText("USB 独占 · DSP EQ (不重采样)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("eq_active_output_device_pill").assertIsDisplayed()
        composeTestRule.onNodeWithText("WH-1000XM5").assertIsDisplayed()
        composeTestRule.onNodeWithText("前级衰减: -3.2 dB").assertIsDisplayed()
        composeTestRule.onNodeWithTag("eq_response_chart").assertIsDisplayed()

        // Bypass toggle must be completely removed
        assertEquals(
            0,
            composeTestRule.onAllNodesWithTag("eq_bypass_toggle").fetchSemanticsNodes().size
        )

        composeTestRule.onNodeWithTag("eq_master_switch").performClick()
        assertEquals(true, enabledChangedTo)
    }

    @Test
    fun signalPathBadge_reflectsAllOutputRouteStatuses() {
        val statusLabels = mapOf(
            EqOutputRouteStatus.BIT_PERFECT_DIRECT to "USB 独占 · Bit-Perfect 直通",
            EqOutputRouteStatus.USB_EXCLUSIVE_DSP_EQ to "USB 独占 · DSP EQ (不重采样)",
            EqOutputRouteStatus.USB_EXCLUSIVE_SW_VOLUME to "USB 独占 · 软件音量",
            EqOutputRouteStatus.SYSTEM_DSP_EQ to "系统通道 · DSP EQ",
            EqOutputRouteStatus.SYSTEM_BYPASS to "系统通道 · 直通"
        )

        val statusState = mutableStateOf(EqOutputRouteStatus.BIT_PERFECT_DIRECT)
        composeTestRule.setContent {
            MaterialTheme {
                ParametricEqContent(
                    eqState = EqState(outputRouteStatus = statusState.value),
                    callbacks = ParametricEqCallbacks(),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }
        composeTestRule.waitForIdle()

        statusLabels.forEach { (status, expectedLabel) ->
            composeTestRule.runOnUiThread {
                statusState.value = status
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText(expectedLabel).assertIsDisplayed()
        }
    }

    @Test
    fun highBoostWarning_isShownOnlyWhenFlagged() {
        render(EqState(hasHighBoostWarning = true, peakGainDb = 8.0, effectivePreampDb = -8.0))
        composeTestRule.onNodeWithTag("eq_high_boost_warning").assertIsDisplayed()
        composeTestRule.onNodeWithText("当前提升超过 +6 dB，已自动降低前级增益以防削波").assertIsDisplayed()
    }

    @Test
    fun highBoostWarning_isHiddenWhenNotFlagged() {
        render(EqState(hasHighBoostWarning = false, peakGainDb = 2.0, effectivePreampDb = -2.0))
        assertEquals(
            0,
            composeTestRule.onAllNodesWithTag("eq_high_boost_warning").fetchSemanticsNodes().size
        )
    }

    @Test
    fun modeTabs_invokeOnSetModeCallback() {
        var selectedMode: EqMode? = null
        val modeState = mutableStateOf(EqMode.MANUAL)
        composeTestRule.setContent {
            MaterialTheme {
                ParametricEqContent(
                    eqState = EqState(mode = modeState.value),
                    callbacks = ParametricEqCallbacks(onSetMode = {
                        selectedMode = it
                        modeState.value = it
                    }),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("eq_mode_correction").performClick()
        composeTestRule.waitForIdle()
        assertEquals(EqMode.HEADPHONE_CORRECTION, selectedMode)

        composeTestRule.onNodeWithTag("eq_mode_match").performClick()
        composeTestRule.waitForIdle()
        assertEquals(EqMode.HEADPHONE_MATCH, selectedMode)

        composeTestRule.onNodeWithTag("eq_mode_manual").performClick()
        composeTestRule.waitForIdle()
        assertEquals(EqMode.MANUAL, selectedMode)
    }

    @Test
    fun manualMode_addBandAndRenderPresets() {
        var updatedBands: List<EqBand>? = null
        var appliedPreset: UserEqPreset? = null
        val userPreset = UserEqPreset(
            id = "u1",
            name = "夜间人声",
            bands = listOf(EqBand(FilterType.PEAK, 1500.0, 2.0, 1.2, true))
        )

        render(
            state = EqState(
                mode = EqMode.MANUAL,
                manualBands = listOf(EqBand(FilterType.PEAK, 1000.0, 1.5, 1.41, true)),
                userPresets = listOf(userPreset)
            ),
            callbacks = ParametricEqCallbacks(
                onUpdateManualBands = { updatedBands = it },
                onApplyUserPreset = { appliedPreset = it }
            )
        )

        composeTestRule.onNodeWithTag("eq_band_card_0").assertIsDisplayed()
        composeTestRule.onNodeWithTag("eq_add_band").performClick()
        composeTestRule.waitForIdle()
        assertEquals(2, updatedBands?.size)

        composeTestRule.onNodeWithTag("eq_user_preset_u1").performClick()
        composeTestRule.waitForIdle()
        assertEquals("u1", appliedPreset?.id)
    }

    @Test
    fun correctionMode_refreshCatalogSelectAndShowAttribution() {
        var refreshed = false
        var selectedPreset: OpraHeadphonePreset? = null
        var cleared = false

        render(
            state = EqState(
                mode = EqMode.HEADPHONE_CORRECTION,
                opraCatalog = listOf(presetA, presetB),
                selectedHeadphoneA = presetA
            ),
            callbacks = ParametricEqCallbacks(
                onRefreshOpraCatalog = { refreshed = true },
                onSelectHeadphoneA = {
                    selectedPreset = it
                    if (it == null) cleared = true
                }
            )
        )

        composeTestRule.onNodeWithText("预设目录在线获取，仅本地缓存当前使用方案").assertIsDisplayed()
        composeTestRule.onNodeWithText("已加载 2 个耳机预设").assertIsDisplayed()
        composeTestRule.onNodeWithTag("eq_opra_attribution").assertIsDisplayed()
        composeTestRule.onNodeWithText("数据来源：OPRA (CC BY-SA 4.0)").assertIsDisplayed()

        composeTestRule.onNodeWithTag("eq_opra_refresh").performClick()
        assertTrue(refreshed)

        composeTestRule.onNodeWithText("清除").performClick()
        assertTrue(cleared)
        assertNull(selectedPreset)
    }

    @Test
    fun matchMode_showsWarningsAndAttributionAndDefaultStrictToggleOn() {
        render(
            state = EqState(
                mode = EqMode.HEADPHONE_MATCH,
                opraCatalog = listOf(presetA, presetB),
                selectedHeadphoneA = presetA,
                selectedHeadphoneB = presetB,
                matchCompatibility = MatchCompatibility.CROSS_FORM_FACTOR,
                matchWarnings = listOf(
                    "跨作者测量差异可能影响模拟准确度",
                    "头戴式与入耳式声学耦合不同，10 kHz+ 频段仅供参考"
                )
            )
        )

        composeTestRule.onNodeWithTag("eq_match_slot_a").assertIsDisplayed()
        composeTestRule.onNodeWithTag("eq_match_slot_b").assertIsDisplayed()
        composeTestRule.onNodeWithTag("eq_match_strict_toggle").assertIsOn()
        composeTestRule.onNodeWithTag("eq_match_warnings").assertIsDisplayed()
        composeTestRule.onNodeWithText("• 跨作者测量差异可能影响模拟准确度").assertIsDisplayed()
        composeTestRule.onNodeWithTag("parametric_eq_content")
            .performScrollToNode(hasTestTag("eq_opra_attribution"))
        composeTestRule.onNodeWithTag("eq_opra_attribution").assertIsDisplayed()
    }

    @Test
    fun matchMode_handlesLargeTwelveThousandOpraCatalogLazilyWithoutBlocking() {
        val largeCatalog = List(12_000) { idx ->
            OpraHeadphonePreset(
                id = "opra_preset_$idx",
                vendor = "Vendor${idx % 200}",
                model = "Model $idx",
                formFactor = if (idx % 2 == 0) HeadphoneFormFactor.OVER_EAR else HeadphoneFormFactor.IN_EAR,
                author = if (idx % 3 == 0) "oratory1990" else "AutoEQ",
                targetCurve = "Harman 2018",
                bands = listOf(EqBand(FilterType.PEAK, 1000.0, 1.0, 1.4, true))
            )
        }

        render(
            state = EqState(
                mode = EqMode.HEADPHONE_MATCH,
                opraCatalog = largeCatalog
            )
        )

        composeTestRule.onNodeWithText("已加载 12000 个耳机预设").assertIsDisplayed()
        composeTestRule.onNodeWithTag("parametric_eq_content")
            .performScrollToNode(hasTestTag("eq_opra_result_count"))
        composeTestRule.onNodeWithText("共 12000 项").assertIsDisplayed()

        val filtered = filterOpraCatalog(
            catalog = largeCatalog,
            searchQuery = "vendor12 model 11212",
            formFactorFilter = HeadphoneFormFactor.OVER_EAR
        )
        assertEquals(1, filtered.size)
        assertEquals("opra_preset_11212", filtered.first().id)
    }

    @Test
    fun footer_showsActiveOutputDeviceSwitchHardwareVolumeSwitchAndSafetyNote() {
        var hwVolChangedTo: Boolean? = null
        var rememberDeviceChangedTo: Boolean? = null

        render(
            state = EqState(
                rememberPerOutputDevice = true,
                activeOutputDeviceKey = "2FC6:F016",
                activeOutputDeviceName = "MOONDROP Dawn Pro",
                activeOutputDeviceType = AudioOutputDeviceType.USB_AUDIO,
                savedDeviceProfileCount = 2,
                preferUsbHardwareVolume = false,
                isUsbHardwareVolumeActive = false
            ),
            callbacks = ParametricEqCallbacks(
                onSetPreferUsbHardwareVolume = { hwVolChangedTo = it },
                onSetRememberPerOutputDevice = { rememberDeviceChangedTo = it }
            )
        )

        composeTestRule.onNodeWithTag("parametric_eq_content")
            .performScrollToNode(hasText("独占模式可能绕过系统音量，调整前请先调低音量"))

        composeTestRule.onNodeWithText("按输出设备自动切换 EQ 预设")
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("当前设备：MOONDROP Dawn Pro · 已记忆 2 个设备")
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("USB 独占优先 DAC 硬件音量")
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("独占模式可能绕过系统音量，调整前请先调低音量")
            .assertIsDisplayed()

        composeTestRule.onNodeWithTag("eq_hw_vol_switch").performClick()
        assertEquals(true, hwVolChangedTo)

        composeTestRule.onNodeWithTag("eq_remember_device_switch").performClick()
        assertEquals(false, rememberDeviceChangedTo)
    }

    @Test
    fun correctionMode_showsLoadingAndErrorStates() {
        render(
            state = EqState(
                mode = EqMode.HEADPHONE_CORRECTION,
                isOpraLoading = true,
                opraError = "网络不可用"
            )
        )

        composeTestRule.onNodeWithTag("eq_opra_loading").assertIsDisplayed()
        composeTestRule.onNodeWithText("预设加载失败：网络不可用").assertIsDisplayed()
        composeTestRule.onNodeWithText("重试").assertIsDisplayed()
    }

    @Test
    fun squiglinkMode_rendersSourceAndTargetSelectorsFittingBannerAndAttribution() {
        var switchedSource: Akari.NCM.player.core.eq.EqCatalogSource? = null
        var switchedTarget: Akari.NCM.player.core.eq.SquigTargetCurve? = null

        val squigPreset = OpraHeadphonePreset(
            id = "squig:superreview_iem:moondrop starfield 3",
            vendor = "Moondrop",
            model = "Starfield 3",
            formFactor = HeadphoneFormFactor.IN_EAR,
            author = "Super* Review",
            targetCurve = "Harman IE 2019 (711)",
            source = "Squig.link",
            bands = listOf(EqBand(FilterType.LOW_SHELF, 105.0, 3.5, 0.71, true)),
            license = "Squig.link Community Measurements",
            squigMeasurement = Akari.NCM.player.core.eq.SquigMeasurementRef(
                siteId = "superreview_iem",
                siteName = "Super* Review",
                dataBaseUrl = "https://squig.link/data",
                fileStem = "Moondrop Starfield 3"
            )
        )

        render(
            state = EqState(
                mode = EqMode.HEADPHONE_CORRECTION,
                catalogSource = Akari.NCM.player.core.eq.EqCatalogSource.SQUIGLINK,
                squigTargetCurve = Akari.NCM.player.core.eq.SquigTargetCurve.AUTO,
                isFittingSquigEq = true,
                opraCatalog = listOf(squigPreset),
                selectedHeadphoneA = squigPreset
            ),
            callbacks = ParametricEqCallbacks(
                onSetCatalogSource = { switchedSource = it },
                onSetSquigTargetCurve = { switchedTarget = it }
            )
        )

        composeTestRule.onNodeWithText("Squig.link 在线频响库").assertIsDisplayed()
        composeTestRule.onNodeWithTag("eq_squig_fitting").assertIsDisplayed()
        composeTestRule.onNodeWithText("数据来源：Squig.link 社区频响 · 端侧 Biquad AutoEQ 拟合").assertIsDisplayed()

        composeTestRule.onNodeWithTag("eq_squig_target_ORATORY_IE").performClick()
        assertEquals(Akari.NCM.player.core.eq.SquigTargetCurve.ORATORY_IE, switchedTarget)

        composeTestRule.onNodeWithTag("eq_source_opra").performClick()
        assertEquals(Akari.NCM.player.core.eq.EqCatalogSource.OPRA, switchedSource)
    }

    @Test
    fun preampControlCard_isVisibleInMatchModeSupportsOffsetResetAndClippingHint() {
        var offsetSetTo: Double? = null
        var autoSetTo: Boolean? = null

        render(
            state = EqState(
                isEnabled = true,
                mode = EqMode.HEADPHONE_MATCH,
                activeBands = listOf(EqBand(FilterType.LOW_SHELF, 80.0, 6.5, 0.71, true)),
                autoPreampEnabled = true,
                autoPreampDb = -7.0,
                preampOffsetDb = 4.0,
                effectivePreampDb = -3.0,
                peakGainDb = 6.5,
                hasHighBoostWarning = true,
                selectedHeadphoneA = presetA,
                selectedHeadphoneB = presetB
            ),
            callbacks = ParametricEqCallbacks(
                onSetAutoPreamp = { autoSetTo = it },
                onSetPreampOffsetDb = { offsetSetTo = it }
            )
        )

        composeTestRule.onNodeWithTag("eq_preamp_control_card").assertIsDisplayed()
        composeTestRule.onNodeWithText("自动 -7.0 dB + 偏移 +4.0 dB = -3.0 dB").assertIsDisplayed()
        composeTestRule.onNodeWithTag("eq_preamp_offset_slider").assertIsDisplayed()
        composeTestRule.onNodeWithText("+4.0 dB").assertIsDisplayed()
        composeTestRule.onNodeWithTag("eq_clipping_headroom_hint").assertIsDisplayed()

        composeTestRule.onNodeWithTag("eq_preamp_offset_reset").performClick()
        assertEquals(0.0, offsetSetTo!!, 1e-6)

        composeTestRule.onNodeWithTag("eq_auto_preamp_switch").performClick()
        assertEquals(false, autoSetTo)
    }

    @Test
    fun manualStyleSwitcher_togglesBetweenGraphicAndParametricViews() {
        var switchedStyle: ManualEqStyle? = null
        val styleState = mutableStateOf(ManualEqStyle.GRAPHIC)

        composeTestRule.setContent {
            MaterialTheme {
                ParametricEqContent(
                    eqState = EqState(
                        mode = EqMode.MANUAL,
                        manualEqStyle = styleState.value,
                        graphicEqGainsDb = GraphicEqDefaults.FLAT_GAINS
                    ),
                    callbacks = ParametricEqCallbacks(
                        onSetManualEqStyle = {
                            switchedStyle = it
                            styleState.value = it
                        }
                    ),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("eq_manual_style_switcher").assertIsDisplayed()
        composeTestRule.onNodeWithTag("eq_graphic_faders_card").assertIsDisplayed()
        assertEquals(
            0,
            composeTestRule.onAllNodesWithTag("eq_add_band").fetchSemanticsNodes().size
        )

        composeTestRule.onNodeWithTag("eq_manual_style_parametric").performClick()
        composeTestRule.waitForIdle()
        assertEquals(ManualEqStyle.PARAMETRIC, switchedStyle)
        composeTestRule.onNodeWithTag("eq_add_band").assertIsDisplayed()

        composeTestRule.onNodeWithTag("eq_manual_style_graphic").performClick()
        composeTestRule.waitForIdle()
        assertEquals(ManualEqStyle.GRAPHIC, switchedStyle)
        composeTestRule.onNodeWithTag("eq_graphic_faders_card").assertIsDisplayed()
    }

    @Test
    fun manualGraphicEq_presetsFadersResetAndConvertCallbacksWork() {
        val popPreset = GraphicEqPresets.BUILT_IN.first { it.id == "pop" }
        var latestGains: List<Double> = GraphicEqDefaults.FLAT_GAINS
        var convertedCalled = false
        val gainsState = mutableStateOf(GraphicEqDefaults.FLAT_GAINS)

        composeTestRule.setContent {
            MaterialTheme {
                ParametricEqContent(
                    eqState = EqState(
                        isEnabled = true,
                        mode = EqMode.MANUAL,
                        manualEqStyle = ManualEqStyle.GRAPHIC,
                        graphicEqGainsDb = gainsState.value,
                        activeBands = GraphicEqDefaults.toEqBands(gainsState.value)
                    ),
                    callbacks = ParametricEqCallbacks(
                        onUpdateGraphicEqGains = { updated ->
                            latestGains = updated
                            gainsState.value = updated
                        },
                        onConvertGraphicToParametric = {
                            convertedCalled = true
                        }
                    ),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }
        composeTestRule.waitForIdle()

        // All 10 vertical faders and endpoint frequency labels are visible
        for (i in 0 until GraphicEqDefaults.BAND_COUNT) {
            composeTestRule.onNodeWithTag("eq_graphic_band_$i").assertIsDisplayed()
        }
        composeTestRule.onNodeWithText("31").assertIsDisplayed()
        composeTestRule.onNodeWithText("1k").assertIsDisplayed()
        composeTestRule.onNodeWithText("16k").assertIsDisplayed()

        // Select built-in Pop preset
        composeTestRule.onNodeWithTag("eq_graphic_preset_pop").performClick()
        composeTestRule.waitForIdle()
        assertEquals(popPreset.gainsDb, latestGains)

        // Adjust band #5 (1 kHz) via accessibility SetProgress -> snaps to 0.5 dB step & becomes 自定义
        composeTestRule.onNodeWithTag("eq_graphic_band_5")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(4.4f) }
        composeTestRule.waitForIdle()
        assertEquals(4.5, latestGains[5], 1e-6)
        composeTestRule.onNodeWithText("自定义").assertIsDisplayed()

        // Tap value readout of band #5 to reset single band to 0 dB
        composeTestRule.onNodeWithTag("eq_graphic_band_value_5").performClick()
        composeTestRule.waitForIdle()
        assertEquals(0.0, latestGains[5], 1e-6)

        // Convert to parametric PEQ
        composeTestRule.onNodeWithTag("eq_graphic_to_parametric").performClick()
        composeTestRule.waitForIdle()
        assertTrue(convertedCalled)

        // Reset all 10 bands to flat
        composeTestRule.onNodeWithTag("eq_graphic_reset").performClick()
        composeTestRule.waitForIdle()
        assertEquals(GraphicEqDefaults.FLAT_GAINS, latestGains)
    }

    @Test
    fun dragHandleAndHorizontalCutoutHelpers_avoidFrontCameraCutout() {
        assertEquals(22.dp, resolveParametricEqDragHandleTopPadding(0.dp))
        assertEquals(22.dp, resolveParametricEqDragHandleBottomPadding(0.dp))

        assertEquals(22.dp, resolveParametricEqDragHandleTopPadding(6.dp))
        assertEquals(12.dp, resolveParametricEqDragHandleBottomPadding(6.dp))

        assertEquals(56.dp, resolveParametricEqDragHandleTopPadding(44.dp))
        assertEquals(12.dp, resolveParametricEqDragHandleBottomPadding(44.dp))

        assertEquals(36.dp, resolveSheetHorizontalCutoutInset(cutoutInset = 36.dp, sheetSideMargin = 0.dp))
        assertEquals(16.dp, resolveSheetHorizontalCutoutInset(cutoutInset = 36.dp, sheetSideMargin = 20.dp))
        assertEquals(0.dp, resolveSheetHorizontalCutoutInset(cutoutInset = 36.dp, sheetSideMargin = 100.dp))
    }

    @Test
    fun dragHandle_shiftsPillBelowFrontCameraCutoutWhileContainerStartsAtTopEdge() {
        val cutoutHeight = 44.dp
        composeTestRule.setContent {
            MaterialTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    ParametricEqDragHandle(topSafeInset = cutoutHeight)
                    ParametricEqContent(
                        eqState = EqState(),
                        callbacks = ParametricEqCallbacks(),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp)
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        val handleBounds = composeTestRule.onNodeWithTag("eq_drag_handle").getUnclippedBoundsInRoot()
        val pillBounds = composeTestRule.onNodeWithTag("eq_drag_handle_pill").getUnclippedBoundsInRoot()
        val titleBounds = composeTestRule.onNodeWithText("参数均衡器 (PEQ)").getUnclippedBoundsInRoot()

        assertTrue(
            "Drag handle container should start at the top edge for immersive edge-to-edge rendering, actual=${handleBounds.top}",
            handleBounds.top <= 1.dp
        )
        assertTrue(
            "Drag handle pill must clear the front camera cutout ($cutoutHeight), actual=${pillBounds.top}",
            pillBounds.top >= cutoutHeight + 11.dp
        )
        assertTrue(
            "PEQ title must sit below the drag handle pill, pillBottom=${pillBounds.bottom}, titleTop=${titleBounds.top}",
            titleBounds.top >= pillBounds.bottom + 11.dp
        )
    }
}
