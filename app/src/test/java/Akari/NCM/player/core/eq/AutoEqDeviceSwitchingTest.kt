package Akari.NCM.player.core.eq

import Akari.NCM.player.core.UsbDeviceDetails
import android.media.AudioDeviceInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AutoEqDeviceSwitchingTest {

    private val presetXm5 = OpraHeadphonePreset(
        id = "opra_sony_xm5",
        vendor = "Sony",
        model = "WH-1000XM5",
        formFactor = HeadphoneFormFactor.OVER_EAR,
        author = "oratory1990",
        targetCurve = "Harman Over-Ear 2018",
        bands = listOf(EqBand(FilterType.PEAK, 200.0, -3.5, 0.8, true))
    )

    private val presetAria = OpraHeadphonePreset(
        id = "opra_moondrop_aria",
        vendor = "Moondrop",
        model = "Aria",
        formFactor = HeadphoneFormFactor.IN_EAR,
        author = "crinacle",
        targetCurve = "Harman In-Ear 2019",
        bands = listOf(EqBand(FilterType.PEAK, 3000.0, 2.5, 1.8, true))
    )

    @Before
    fun setUp() {
        EqPrefs.resetForTesting()
    }

    @After
    fun tearDown() {
        EqPrefs.resetForTesting()
    }

    @Test
    fun resolver_prefersRoutedDeviceOverOtherConnectedDevices() {
        val speaker = RawAudioOutputDescriptor(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "Xiaomi 14")
        val bt = RawAudioOutputDescriptor(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "WH-1000XM5", "AA:BB:CC:DD:EE:FF")

        // User switched output to Speaker via Android media switcher while BT remains connected
        val routedToSpeaker = AudioOutputDeviceResolver.resolveActiveOutputDevice(
            routedOutputs = listOf(speaker),
            allOutputs = listOf(speaker, bt),
            deviceModelName = "Xiaomi 14"
        )
        assertEquals("builtin_speaker", routedToSpeaker.key)
        assertEquals("本机扬声器", routedToSpeaker.displayName)
        assertEquals(AudioOutputDeviceType.BUILTIN_SPEAKER, routedToSpeaker.type)

        // Routed to Bluetooth A2DP
        val routedToBt = AudioOutputDeviceResolver.resolveActiveOutputDevice(
            routedOutputs = listOf(bt),
            allOutputs = listOf(speaker, bt),
            deviceModelName = "Xiaomi 14"
        )
        assertEquals("bt:wh_1000xm5", routedToBt.key)
        assertEquals("WH-1000XM5", routedToBt.displayName)
        assertEquals(AudioOutputDeviceType.BLUETOOTH, routedToBt.type)
    }

    @Test
    fun resolver_ignoresBluetoothScoAndEarpieceAndUnifiesA2dpAndBleKeys() {
        val sco = RawAudioOutputDescriptor(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, "WH-1000XM5")
        val earpiece = RawAudioOutputDescriptor(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, "Phone")
        val speaker = RawAudioOutputDescriptor(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "Phone")
        val a2dp = RawAudioOutputDescriptor(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "WH-1000XM5")
        val bleHeadset = RawAudioOutputDescriptor(26, "WH-1000XM5")

        val onlyScoAndSpeaker = AudioOutputDeviceResolver.resolveActiveOutputDevice(
            routedOutputs = listOf(sco, earpiece),
            allOutputs = listOf(sco, earpiece, speaker),
            deviceModelName = "Phone"
        )
        assertEquals(AudioOutputDevice.BUILTIN_SPEAKER, onlyScoAndSpeaker)

        val resolvedA2dp = AudioOutputDeviceResolver.resolveActiveOutputDevice(
            routedOutputs = listOf(a2dp),
            allOutputs = listOf(a2dp, speaker),
            deviceModelName = "Phone"
        )
        val resolvedBle = AudioOutputDeviceResolver.resolveActiveOutputDevice(
            routedOutputs = listOf(bleHeadset),
            allOutputs = listOf(bleHeadset, speaker),
            deviceModelName = "Phone"
        )
        assertEquals(resolvedA2dp.key, resolvedBle.key)
        assertEquals("bt:wh_1000xm5", resolvedA2dp.key)
    }

    @Test
    fun resolver_preservesLegacyUsbVidPidKeyAndHandlesWiredHeadphones() {
        val usbDetails = UsbDeviceDetails(
            deviceName = "/dev/bus/usb/001/002",
            productName = "MOONDROP Dawn Pro",
            manufacturerName = "MOONDROP",
            vendorId = 0x2FC6,
            productId = 0xF016,
            uacVersion = "UAC 2.0",
            isExclusiveClaimed = true,
            hasPermission = true
        )
        val usbAudio = RawAudioOutputDescriptor(AudioDeviceInfo.TYPE_USB_HEADSET, "MOONDROP Dawn Pro")
        val resolvedUsb = AudioOutputDeviceResolver.resolveActiveOutputDevice(
            routedOutputs = listOf(usbAudio),
            allOutputs = listOf(usbAudio),
            usbDeviceDetails = usbDetails,
            isUsbExclusiveActive = true,
            connectedUsbDeviceName = "MOONDROP Dawn Pro"
        )
        assertEquals("2FC6:F016", resolvedUsb.key)
        assertEquals("MOONDROP Dawn Pro", resolvedUsb.displayName)
        assertEquals(AudioOutputDeviceType.USB_AUDIO, resolvedUsb.type)

        val wired = RawAudioOutputDescriptor(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, "Xiaomi 14")
        val resolvedWired = AudioOutputDeviceResolver.resolveActiveOutputDevice(
            routedOutputs = listOf(wired),
            allOutputs = listOf(wired),
            deviceModelName = "Xiaomi 14"
        )
        assertEquals("wired_headset", resolvedWired.key)
        assertEquals("有线耳机", resolvedWired.displayName)
        assertEquals(AudioOutputDeviceType.WIRED_HEADSET, resolvedWired.type)
    }

    @Test
    fun planner_switchesPresetsBetweenDevicesAndResetsUnconfiguredDeviceWithoutBleed() {
        val btDevice = AudioOutputDevice("bt:wh_1000xm5", "WH-1000XM5", AudioOutputDeviceType.BLUETOOTH)
        val wiredDevice = AudioOutputDevice("wired_headset", "有线耳机", AudioOutputDeviceType.WIRED_HEADSET)
        val speakerDevice = AudioOutputDevice.BUILTIN_SPEAKER

        val btState = EqState(
            isEnabled = true,
            mode = EqMode.HEADPHONE_CORRECTION,
            selectedHeadphoneA = presetXm5,
            activeBands = presetXm5.bands,
            rememberPerOutputDevice = true,
            activeOutputDeviceKey = btDevice.key,
            activeOutputDeviceName = btDevice.displayName,
            activeOutputDeviceType = btDevice.type
        )
        assertTrue(btState.isActive)

        // Switching from Bluetooth (with active OPRA EQ) to unconfigured Built-in Speaker:
        // must snapshot BT profile and reset Speaker to clean disabled state (no EQ bleed).
        val toSpeaker = AutoEqDeviceSwitchPlanner.planDeviceSwitch(
            currentState = btState,
            previousDeviceKey = btDevice.key,
            newDevice = speakerDevice,
            previousDeviceHasSavedProfile = false,
            savedProfileForNewDevice = null
        )
        assertNotNull(toSpeaker.snapshotPreviousProfile)
        assertEquals(btDevice.key, toSpeaker.snapshotPreviousProfile!!.first)
        assertTrue(toSpeaker.snapshotPreviousProfile!!.second.eqEnabled)
        assertEquals(presetXm5.id, toSpeaker.snapshotPreviousProfile!!.second.activeOpraHeadphoneA?.id)
        assertTrue(toSpeaker.resetToDefaultForUnconfigured)
        assertFalse(toSpeaker.nextState.isEnabled)
        assertEquals(EqMode.MANUAL, toSpeaker.nextState.mode)
        assertNull(toSpeaker.nextState.selectedHeadphoneA)
        assertEquals(speakerDevice.key, toSpeaker.nextState.activeOutputDeviceKey)

        // Save wired profile and switch from Speaker -> Wired: restores wired OPRA preset & enables EQ.
        val wiredProfile = AudioDeviceEqProfile(
            deviceKey = wiredDevice.key,
            deviceName = wiredDevice.displayName,
            mode = EqMode.HEADPHONE_CORRECTION,
            eqEnabled = true,
            activeOpraHeadphoneA = presetAria
        )
        val toWired = AutoEqDeviceSwitchPlanner.planDeviceSwitch(
            currentState = toSpeaker.nextState,
            previousDeviceKey = speakerDevice.key,
            newDevice = wiredDevice,
            previousDeviceHasSavedProfile = false,
            savedProfileForNewDevice = wiredProfile
        )
        assertTrue(toWired.restoredFromProfile)
        assertTrue(toWired.nextState.isEnabled)
        assertEquals(EqMode.HEADPHONE_CORRECTION, toWired.nextState.mode)
        assertEquals(presetAria.id, toWired.nextState.selectedHeadphoneA?.id)
        assertEquals(wiredDevice.key, toWired.nextState.activeOutputDeviceKey)

        // Switch back to BT using snapshotted profile: restores WH-1000XM5 preset.
        val backToBt = AutoEqDeviceSwitchPlanner.planDeviceSwitch(
            currentState = toWired.nextState,
            previousDeviceKey = wiredDevice.key,
            newDevice = btDevice,
            previousDeviceHasSavedProfile = true,
            savedProfileForNewDevice = toSpeaker.snapshotPreviousProfile!!.second
        )
        assertTrue(backToBt.restoredFromProfile)
        assertTrue(backToBt.nextState.isEnabled)
        assertEquals(presetXm5.id, backToBt.nextState.selectedHeadphoneA?.id)
    }

    @Test
    fun planner_doesNotSwitchWhenRememberPerOutputDeviceIsDisabled() {
        val btDevice = AudioOutputDevice("bt:wh_1000xm5", "WH-1000XM5", AudioOutputDeviceType.BLUETOOTH)
        val speakerDevice = AudioOutputDevice.BUILTIN_SPEAKER
        val state = EqState(
            isEnabled = true,
            mode = EqMode.HEADPHONE_CORRECTION,
            selectedHeadphoneA = presetXm5,
            rememberPerOutputDevice = false,
            activeOutputDeviceKey = btDevice.key,
            activeOutputDeviceName = btDevice.displayName,
            activeOutputDeviceType = btDevice.type
        )

        val plan = AutoEqDeviceSwitchPlanner.planDeviceSwitch(
            currentState = state,
            previousDeviceKey = btDevice.key,
            newDevice = speakerDevice,
            previousDeviceHasSavedProfile = false,
            savedProfileForNewDevice = null
        )
        assertFalse(plan.restoredFromProfile)
        assertFalse(plan.resetToDefaultForUnconfigured)
        assertTrue(plan.nextState.isEnabled)
        assertEquals(presetXm5.id, plan.nextState.selectedHeadphoneA?.id)
        assertEquals(speakerDevice.key, plan.nextState.activeOutputDeviceKey)
    }

    @Test
    fun eqState_isActiveImmediatelyWhenEnabledWithoutBypassSetting() {
        val bands = listOf(EqBand(FilterType.PEAK, 1000.0, 3.0, 1.41, true))
        val disabled = EqState(isEnabled = false, activeBands = bands)
        val enabled = EqState(isEnabled = true, activeBands = bands)
        assertFalse(disabled.isActive)
        assertTrue(enabled.isActive)
    }

    @Test
    fun planner_snapshotsRestoresAndResetsPreampOffsetAcrossDeviceSwitches() {
        val btDevice = AudioOutputDevice("bt:vivo_tws_4", "vivo TWS 4", AudioOutputDeviceType.BLUETOOTH)
        val speakerDevice = AudioOutputDevice.BUILTIN_SPEAKER

        val btState = EqState(
            isEnabled = true,
            mode = EqMode.HEADPHONE_MATCH,
            autoPreampEnabled = true,
            preampOffsetDb = 4.5,
            selectedHeadphoneA = presetXm5,
            selectedHeadphoneB = presetAria,
            rememberPerOutputDevice = true,
            activeOutputDeviceKey = btDevice.key,
            activeOutputDeviceName = btDevice.displayName,
            activeOutputDeviceType = btDevice.type
        )

        val toSpeaker = AutoEqDeviceSwitchPlanner.planDeviceSwitch(
            currentState = btState,
            previousDeviceKey = btDevice.key,
            newDevice = speakerDevice,
            previousDeviceHasSavedProfile = false,
            savedProfileForNewDevice = null
        )
        assertEquals(4.5, toSpeaker.snapshotPreviousProfile!!.second.preampOffsetDb, 1e-6)
        assertEquals(0.0, toSpeaker.nextState.preampOffsetDb, 1e-6)

        val backToBt = AutoEqDeviceSwitchPlanner.planDeviceSwitch(
            currentState = toSpeaker.nextState,
            previousDeviceKey = speakerDevice.key,
            newDevice = btDevice,
            previousDeviceHasSavedProfile = false,
            savedProfileForNewDevice = toSpeaker.snapshotPreviousProfile!!.second
        )
        assertEquals(4.5, backToBt.nextState.preampOffsetDb, 1e-6)
    }

    @Test
    fun planner_snapshotsRestoresAndResetsGraphicEqAcrossDeviceSwitches() {
        val btDevice = AudioOutputDevice("bt:airpods_pro", "AirPods Pro", AudioOutputDeviceType.BLUETOOTH)
        val speakerDevice = AudioOutputDevice.BUILTIN_SPEAKER
        val rockGains = GraphicEqPresets.BUILT_IN.first { it.id == "rock" }.gainsDb

        val btState = EqState(
            isEnabled = true,
            mode = EqMode.MANUAL,
            manualEqStyle = ManualEqStyle.GRAPHIC,
            graphicEqGainsDb = rockGains,
            rememberPerOutputDevice = true,
            activeOutputDeviceKey = btDevice.key,
            activeOutputDeviceName = btDevice.displayName,
            activeOutputDeviceType = btDevice.type
        )

        val toSpeaker = AutoEqDeviceSwitchPlanner.planDeviceSwitch(
            currentState = btState,
            previousDeviceKey = btDevice.key,
            newDevice = speakerDevice,
            previousDeviceHasSavedProfile = false,
            savedProfileForNewDevice = null
        )
        assertNotNull(toSpeaker.snapshotPreviousProfile)
        assertEquals(ManualEqStyle.GRAPHIC, toSpeaker.snapshotPreviousProfile!!.second.manualEqStyle)
        assertEquals(rockGains, toSpeaker.snapshotPreviousProfile!!.second.graphicEqGainsDb)
        assertEquals(ManualEqStyle.GRAPHIC, toSpeaker.nextState.manualEqStyle)
        assertEquals(GraphicEqDefaults.FLAT_GAINS, toSpeaker.nextState.graphicEqGainsDb)

        val backToBt = AutoEqDeviceSwitchPlanner.planDeviceSwitch(
            currentState = toSpeaker.nextState,
            previousDeviceKey = speakerDevice.key,
            newDevice = btDevice,
            previousDeviceHasSavedProfile = false,
            savedProfileForNewDevice = toSpeaker.snapshotPreviousProfile!!.second
        )
        assertTrue(backToBt.restoredFromProfile)
        assertEquals(ManualEqStyle.GRAPHIC, backToBt.nextState.manualEqStyle)
        assertEquals(rockGains, backToBt.nextState.graphicEqGainsDb)
    }
}
