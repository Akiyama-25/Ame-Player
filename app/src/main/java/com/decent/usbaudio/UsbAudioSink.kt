package com.decent.usbaudio

import Akari.NCM.player.core.AppLogger
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer

/**
 * ExoPlayer [AudioSink] wrapper that delivers direct bit-perfect PCM to a
 * USB Audio Class (1.0 & 2.0) DAC via Linux usbdevfs isochronous transfers,
 * bypassing the Android audio stack (AudioFlinger, AudioTrack, AAudio).
 */
@OptIn(UnstableApi::class)
class UsbAudioSink(
    private val delegate: DefaultAudioSink,
    private val context: Context,
    private val config: UsbAudioSinkConfig = UsbAudioSinkConfig(),
    private val loudnessAudioProcessor: Akari.NCM.player.player.LoudnessAudioProcessor? = null
) : ForwardingAudioSink(delegate) {

    companion object {
        private const val TAG = "UsbAudioSink"
        private const val APP_LOG_TAG = "[AME_USB_AUDIO]"
        private const val QUEUE_BACKPRESSURE_THRESHOLD = 16
    }

    private val usbAudioDevice = UsbAudioDevice.getInstance(context)
    private var usbAudioStream: UsbAudioStream? = null
    private var usbStreamingThread: UsbStreamingThread? = null

    private var currentEncoding: Int = C.ENCODING_PCM_16BIT
    private var currentSampleRate: Int = 0
    private var currentChannelCount: Int = 0
    private var activeEncoding: Int = C.ENCODING_PCM_16BIT
    private var activeSampleRate: Int = 0
    private var activeChannelCount: Int = 0

    private fun readSystemVolumeRatio(): Float {
        return runCatching {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val current = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
            val max = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0
            if (max > 0) (current.toFloat() / max.toFloat()).coerceIn(0f, 1f) else 0.5f
        }.getOrDefault(0.5f)
    }

    private var standardVolume: Float = readSystemVolumeRatio()
    private var exclusiveVolume: Float = standardVolume
    @Volatile
    private var preferHardwareVolume: Boolean = false
    @Volatile
    private var hardwareVolumeActive: Boolean = false
    private var delegateMuted: Boolean = false
    private var handleBufferCallCount: Long = 0

    private var usbStartMediaTimeUs: Long = 0L
    private var usbStartFramesWritten: Long = 0L
    private var usbStartMediaTimeNeedsInit: Boolean = true
    private var handledEndOfStream: Boolean = false
    private var isPlaying: Boolean = false

    @Volatile
    private var attachedPlayer: Player? = null

    fun isExclusiveStreamActive(): Boolean = config.bitPerfectEnabled && usbAudioStream?.isAlive == true

    fun setPreferHardwareVolume(enabled: Boolean) {
        if (preferHardwareVolume != enabled) {
            preferHardwareVolume = enabled
            applyExclusiveVolumeToStream(exclusiveVolume)
        }
    }

    fun isHardwareVolumeActive(): Boolean = isExclusiveStreamActive() && hardwareVolumeActive

    fun isHardwareVolumeSupported(): Boolean = usbAudioDevice.supportsHardwareVolume

    fun setBitPerfectEnabled(enabled: Boolean) {
        if (config.bitPerfectEnabled != enabled) {
            config.bitPerfectEnabled = enabled
            Log.i(TAG, "setBitPerfectEnabled: $enabled")
            if (enabled) {
                startUsbStreamIfReady()
                if (usbAudioStream?.isAlive == true) {
                    if (config.forceRouteToSpeaker) forceMediaToSpeaker()
                    muteDelegateIfNeeded()
                }
            } else {
                releaseUsbStream()
                unmuteDelegateIfNeeded()
            }
        }
    }

    fun onUsbPermissionGranted() {
        if (config.bitPerfectEnabled) {
            startUsbStreamIfReady()
            if (usbAudioStream?.isAlive == true) {
                if (config.forceRouteToSpeaker) forceMediaToSpeaker()
                muteDelegateIfNeeded()
            }
        }
    }

    private fun startUsbStreamIfReady() {
        if ((activeSampleRate != currentSampleRate || usbAudioStream == null) && currentSampleRate > 0 && currentChannelCount > 0) {
            val device = usbAudioDevice.findUsbAudioDevice()
            if (device != null && usbAudioDevice.hasPermission(device)) {
                configureUsbBitPerfect(currentSampleRate, currentChannelCount, currentEncoding)
                if (isPlaying) {
                    usbStreamingThread?.resumeStreaming()
                }
            }
        }
    }

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        val enc = inputFormat.pcmEncoding
        val targetEncoding = if (enc != Format.NO_VALUE && enc != C.ENCODING_INVALID) enc else currentEncoding
        currentEncoding = targetEncoding
        handleBufferCallCount = 0
        handledEndOfStream = false
        val sr = inputFormat.sampleRate.takeIf { it > 0 } ?: currentSampleRate
        val ch = inputFormat.channelCount.takeIf { it > 0 } ?: currentChannelCount
        currentSampleRate = sr
        currentChannelCount = ch

        Log.i(TAG, "configure: pcmEncoding=$enc (target=$targetEncoding) rate=$sr ch=$ch bitPerfect=${config.bitPerfectEnabled}")

        if (config.bitPerfectEnabled && sr > 0 && ch > 0) {
            val device = usbAudioDevice.findUsbAudioDevice()
            if (device != null && usbAudioDevice.hasPermission(device)) {
                loudnessAudioProcessor?.let { proc ->
                    runCatching {
                        val fmt = androidx.media3.common.audio.AudioProcessor.AudioFormat(sr, ch, targetEncoding)
                        proc.configure(fmt)
                        proc.flush()
                    }
                }
                configureUsbBitPerfect(sr, ch, targetEncoding)
                if (usbAudioStream?.isAlive == true) {
                    usbStartMediaTimeNeedsInit = true
                    if (config.forceRouteToSpeaker) forceMediaToSpeaker()

                    val safeDelegateFormat = if (inputFormat.sampleRate > 192000) {
                        inputFormat.buildUpon().setSampleRate(192000).build()
                    } else {
                        inputFormat
                    }
                    super.configure(safeDelegateFormat, specifiedBufferSize, outputChannels)
                    muteDelegateIfNeeded()
                    Log.i(TAG, "Delegate configured for timeline clock (muted, routed to speaker)")
                    return
                } else {
                    AppLogger.w(APP_LOG_TAG, "USB exclusive stream failed to activate in configure(), falling back to standard AudioTrack")
                    clearForcedRouting()
                    unmuteDelegateIfNeeded()
                }
            } else if (device != null) {
                Log.w(TAG, "USB DAC found but permission not yet granted")
            }
        }

        super.configure(inputFormat, specifiedBufferSize, outputChannels)

        if (usbAudioStream != null && !config.bitPerfectEnabled) {
            releaseUsbStream()
        }
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int
    ): Boolean {
        val stream = usbAudioStream
        if (config.bitPerfectEnabled && stream?.isAlive == true) {
            handledEndOfStream = false
            muteDelegateIfNeeded()

            if (usbStartMediaTimeNeedsInit) {
                usbStartMediaTimeUs = maxOf(0L, presentationTimeUs)
                usbStartFramesWritten = stream.framesWritten
                usbStartMediaTimeNeedsInit = false
                Log.i(TAG, "Captured usbStartMediaTimeUs=$usbStartMediaTimeUs startFrames=$usbStartFramesWritten")
            }

            val thread = usbStreamingThread ?: return true
            if (thread.queueSize() >= QUEUE_BACKPRESSURE_THRESHOLD) {
                return false
            }

            handleBufferCallCount++
            val snapshot: ByteBuffer = buffer.slice().order(buffer.order())

            if (currentEncoding == C.ENCODING_PCM_FLOAT) {
                val totalSamples = snapshot.remaining() / 4
                if (totalSamples > 0) {
                    val floatBuf = FloatArray(totalSamples)
                    snapshot.asFloatBuffer().get(floatBuf)
                    if (handleBufferCallCount <= 3) {
                        Log.i(TAG, "handleBuffer #$handleBufferCallCount: FLOAT samples=$totalSamples")
                    }
                    thread.enqueue(floatBuf)
                }
            } else {
                val remaining = snapshot.remaining()
                if (remaining > 0) {
                    val rawBytes = ByteArray(remaining)
                    snapshot.get(rawBytes)
                    if (handleBufferCallCount <= 3) {
                        val bps = PcmUtils.bytesPerSample(currentEncoding)
                        Log.i(TAG, "handleBuffer #$handleBufferCallCount: RAW ${bps * 8}bit bytes=$remaining")
                    }
                    thread.enqueueRaw(rawBytes, currentEncoding)
                }
            }

            buffer.position(buffer.limit())
            return true
        }

        unmuteDelegateIfNeeded()
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        if (config.bitPerfectEnabled) {
            val streamAlive = usbAudioStream?.isAlive == true
            if (streamAlive) {
                if (usbStartMediaTimeNeedsInit) return AudioSink.CURRENT_POSITION_NOT_SET
                val frames = usbAudioStream?.framesWritten ?: 0L
                val elapsedFrames = (frames - usbStartFramesWritten).coerceAtLeast(0L)
                return if (currentSampleRate > 0) {
                    usbStartMediaTimeUs + elapsedFrames * C.MICROS_PER_SECOND / currentSampleRate
                } else AudioSink.CURRENT_POSITION_NOT_SET
            }
        }
        return super.getCurrentPositionUs(sourceEnded)
    }

    override fun isEnded(): Boolean {
        if (config.bitPerfectEnabled && usbAudioStream?.isAlive == true) {
            return handledEndOfStream && usbStreamingThread?.hasPendingData() == false
        }
        return super.isEnded()
    }

    override fun hasPendingData(): Boolean {
        if (config.bitPerfectEnabled && usbAudioStream?.isAlive == true) {
            if (usbStreamingThread?.hasPendingData() == true) return true
        }
        return super.hasPendingData()
    }

    override fun playToEndOfStream() {
        handledEndOfStream = true
        super.playToEndOfStream()
    }

    override fun play() {
        super.play()
        isPlaying = true
        usbStreamingThread?.resumeStreaming()
    }

    override fun pause() {
        isPlaying = false
        usbStreamingThread?.pauseStreaming()
        super.pause()
    }

    override fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        standardVolume = clamped
        if (config.bitPerfectEnabled && usbAudioStream?.isAlive == true) {
            muteDelegateIfNeeded()
            return
        }
        delegateMuted = false
        super.setVolume(standardVolume)
    }

    fun setExclusiveVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        exclusiveVolume = clamped
        applyExclusiveVolumeToStream(exclusiveVolume)
        if (config.bitPerfectEnabled && usbAudioStream?.isAlive == true) {
            muteDelegateIfNeeded()
        }
    }

    private fun applyExclusiveVolumeToStream(volume: Float, targetStream: UsbAudioStream? = usbAudioStream) {
        if (preferHardwareVolume && usbAudioDevice.supportsHardwareVolume) {
            if (usbAudioDevice.setHardwareVolume(volume)) {
                hardwareVolumeActive = true
                targetStream?.setVolume(1.0f)
                return
            }
            hardwareVolumeActive = false
            targetStream?.setVolume(volume)
        } else {
            hardwareVolumeActive = false
            targetStream?.setVolume(volume)
        }
    }

    override fun handleDiscontinuity() {
        super.handleDiscontinuity()
        usbStartMediaTimeNeedsInit = true
        loudnessAudioProcessor?.onStreamDiscontinuity()
    }

    override fun flush() {
        super.flush()
        usbStreamingThread?.flush()
        usbAudioStream?.flush()
        usbStartMediaTimeNeedsInit = true
        usbStartFramesWritten = 0L
        handledEndOfStream = false
    }

    override fun reset() {
        usbStartMediaTimeNeedsInit = true
        usbStartFramesWritten = 0L
        handledEndOfStream = false
        super.reset()
    }

    override fun release() {
        releaseUsbStream()
        super.release()
    }

    private fun stopAndReleaseCurrentStream() {
        usbStreamingThread?.stop()
        usbStreamingThread = null
        usbAudioStream?.let { stream ->
            stream.stop()
            val drained = stream.drainUrbs()
            Log.i(TAG, "Old USB stream drained $drained URBs before reconfiguration")
            stream.release()
        }
        usbAudioStream = null
        hardwareVolumeActive = false
        activeSampleRate = 0
        activeChannelCount = 0
    }

    private fun configureUsbBitPerfect(sampleRate: Int, channelCount: Int, encoding: Int) {
        if (sampleRate == activeSampleRate && channelCount == activeChannelCount
            && encoding == activeEncoding && usbAudioStream?.isAlive == true
        ) {
            Log.d(TAG, "USB stream cached for rate=$sampleRate ch=$channelCount bits=$encoding — reusing")
            return
        }

        if (usbAudioStream != null) {
            stopAndReleaseCurrentStream()
        }

        val usbDevice = usbAudioDevice.findUsbAudioDevice() ?: return
        var deviceInfo = usbAudioDevice.openDevice(usbDevice)
        if (deviceInfo == null) {
            Log.e(TAG, "Failed to open USB device")
            return
        }

        // Select best alt setting for this specific sample rate & channel count
        val selectedFormat = UsbAudioDescriptorParser.selectBestAltSetting(
            deviceInfo.altFormats,
            preferredSampleRate = sampleRate,
            preferredChannels = channelCount
        )
        val altSetting = selectedFormat?.altSetting ?: deviceInfo.bestAltSetting
        val bitDepth = selectedFormat?.wireBitDepth ?: deviceInfo.bestBitDepth
        val bitResolution = selectedFormat?.bitResolution ?: bitDepth
        val altEp = usbAudioDevice.getAltEndpointInfo(altSetting)
        val epOut = altEp?.endpointOutAddress ?: deviceInfo.endpointOutAddress
        val epFb = altEp?.endpointFeedbackAddress ?: deviceInfo.endpointFeedbackAddress
        val maxPkt = altEp?.maxPacketSize ?: deviceInfo.maxPacketSize
        val epInterval = altEp?.interval ?: deviceInfo.endpointOutInterval
        val bytesPerFrame = (bitDepth / 8) * channelCount
        val packetsPerSecond = UsbAudioDescriptorParser.computePacketsPerSecond(
            isUac2 = deviceInfo.isUac2,
            bInterval = epInterval,
            sampleRate = sampleRate,
            bytesPerFrame = bytesPerFrame,
            maxPacketSize = maxPkt
        )

        val uacLabel = if (deviceInfo.isUac2) "UAC 2.0" else "UAC 1.0"
        Log.i(
            TAG,
            "Bit-perfect ($uacLabel): alt=$altSetting usb=${bitDepth}bit (res=${bitResolution}bit) epOut=0x${epOut.toString(16)} " +
                "epFb=0x${epFb.toString(16)} maxPkt=$maxPkt interval=$epInterval pps=$packetsPerSecond targetRate=$sampleRate"
        )

        var stream = UsbAudioStream(
            fd = deviceInfo.fd,
            interfaceId = deviceInfo.interfaceId,
            endpointOut = epOut,
            endpointFeedback = epFb,
            sampleRate = sampleRate,
            channelCount = channelCount,
            bitDepth = bitDepth,
            bitResolution = bitResolution,
            maxPacketSize = maxPkt,
            packetsPerSecond = packetsPerSecond
        )

        if (!stream.isReady) {
            Log.e(TAG, "USB stream creation failed")
            AppLogger.e(APP_LOG_TAG, "UsbAudioStream native creation failed for '${deviceInfo.deviceName}'")
            stream.release()
            return
        }

        // Step 1: setAlt(0) -> idle interface & free old ISO rings
        if (!usbAudioDevice.setAltSetting(0)) {
            Log.w(TAG, "setAlt(0) failed — stale fd, reopening device...")
            usbAudioDevice.closeDevice()
            stream.release()
            deviceInfo = usbAudioDevice.openDevice(usbDevice)
            if (deviceInfo == null) {
                Log.e(TAG, "Failed to reopen USB device")
                return
            }
            val reopenedEp = usbAudioDevice.getAltEndpointInfo(altSetting)
            val rEpOut = reopenedEp?.endpointOutAddress ?: deviceInfo.endpointOutAddress
            val rEpFb = reopenedEp?.endpointFeedbackAddress ?: deviceInfo.endpointFeedbackAddress
            val rMaxPkt = reopenedEp?.maxPacketSize ?: deviceInfo.maxPacketSize
            val rInterval = reopenedEp?.interval ?: deviceInfo.endpointOutInterval
            val rPps = UsbAudioDescriptorParser.computePacketsPerSecond(
                isUac2 = deviceInfo.isUac2,
                bInterval = rInterval,
                sampleRate = sampleRate,
                bytesPerFrame = bytesPerFrame,
                maxPacketSize = rMaxPkt
            )
            stream = UsbAudioStream(
                fd = deviceInfo.fd,
                interfaceId = deviceInfo.interfaceId,
                endpointOut = rEpOut,
                endpointFeedback = rEpFb,
                sampleRate = sampleRate,
                channelCount = channelCount,
                bitDepth = bitDepth,
                bitResolution = bitResolution,
                maxPacketSize = rMaxPkt,
                packetsPerSecond = rPps
            )
            if (!stream.isReady) {
                Log.e(TAG, "USB stream recreation failed after reopen")
                stream.release()
                return
            }
            usbAudioDevice.setAltSetting(0)
        }

        val altResult: Boolean
        val rateOk: Boolean
        val verifiedRate: Int
        val clockValid: Boolean

        if (deviceInfo.isUac2) {
            // UAC 2.0 sequence: setAlt(0) -> SET_CUR clock -> wait 20ms -> setAlt(N) -> wait 30ms
            rateOk = usbAudioDevice.setSampleRate(sampleRate, epOut)
            verifiedRate = usbAudioDevice.readSampleRate(epOut)
            clockValid = usbAudioDevice.readClockValid()
            Thread.sleep(20)
            altResult = usbAudioDevice.setAltSetting(altSetting)
            Thread.sleep(30)
        } else {
            // UAC 1.0 sequence: setAlt(N) FIRST so ISO OUT endpoint is active -> SET_CUR on endpoint -> wait 30ms
            altResult = usbAudioDevice.setAltSetting(altSetting)
            Thread.sleep(20)
            rateOk = usbAudioDevice.setSampleRate(sampleRate, epOut)
            verifiedRate = usbAudioDevice.readSampleRate(epOut)
            clockValid = true
            Thread.sleep(30)
        }

        Log.i(
            TAG,
            "Configured ($uacLabel): setAlt($altSetting)=$altResult, setSampleRate($sampleRate)=$rateOk, " +
                "verifiedRate=$verifiedRate, clockValid=$clockValid"
        )

        if (!altResult) {
            AppLogger.e(APP_LOG_TAG, "setAltSetting($altSetting) failed on '${deviceInfo.deviceName}' ($uacLabel)")
            stream.release()
            return
        }

        if (config.forceRouteToSpeaker) forceMediaToSpeaker()
        muteDelegateIfNeeded()
        // Hearing safety: apply hardware/software attenuation BEFORE submitting the first URB
        applyExclusiveVolumeToStream(exclusiveVolume, stream)

        if (!stream.start()) {
            Log.e(TAG, "USB stream start failed")
            AppLogger.e(APP_LOG_TAG, "UsbAudioStream.start() failed for '${deviceInfo.deviceName}' ($uacLabel)")
            hardwareVolumeActive = false
            stream.release()
            return
        }

        usbAudioStream = stream
        usbStartMediaTimeNeedsInit = true
        usbStartFramesWritten = 0L
        activeSampleRate = sampleRate
        activeChannelCount = channelCount
        activeEncoding = encoding
        currentSampleRate = sampleRate
        currentChannelCount = channelCount
        muteDelegateIfNeeded()

        usbStreamingThread?.stop()
        usbStreamingThread = UsbStreamingThread(stream).also { it.start() }

        Log.i(
            TAG,
            "USB bit-perfect stream ACTIVE ($uacLabel): rate=$sampleRate ch=$channelCount bits=$bitDepth " +
                "res=$bitResolution pps=$packetsPerSecond vol=$exclusiveVolume hwVol=$hardwareVolumeActive device=${deviceInfo.deviceName}"
        )
        AppLogger.i(
            APP_LOG_TAG,
            "USB Exclusive Stream ACTIVE ($uacLabel): device='${deviceInfo.deviceName}', " +
                "rate=${sampleRate}Hz (setOk=$rateOk, verified=${verifiedRate}Hz), ch=$channelCount, " +
                "wireBits=${bitDepth}bit (res=${bitResolution}bit), alt=$altSetting, epOut=0x${epOut.toString(16)}, " +
                "maxPkt=$maxPkt, pps=$packetsPerSecond, hwVol=$hardwareVolumeActive"
        )
    }

    private fun releaseUsbStream() {
        usbStreamingThread?.stop()
        usbStreamingThread = null

        val stream = usbAudioStream
        usbAudioStream = null
        hardwareVolumeActive = false
        usbStartMediaTimeNeedsInit = true
        usbStartFramesWritten = 0L
        handledEndOfStream = false
        activeSampleRate = 0
        activeChannelCount = 0
        activeEncoding = C.ENCODING_PCM_16BIT

        if (stream != null) {
            stream.stop()
            val drained = stream.drainUrbs()
            Log.i(TAG, "USB stream drained $drained URBs")
            stream.release()
        }

        usbAudioDevice.closeDeviceAndReset()
        clearForcedRouting()
    }

    private fun muteDelegateIfNeeded() {
        if (!delegateMuted) {
            super.setVolume(0f)
            delegateMuted = true
        }
    }

    private fun unmuteDelegateIfNeeded() {
        if (delegateMuted) {
            super.setVolume(standardVolume)
            delegateMuted = false
        }
    }

    private fun forceMediaToSpeaker() {
        try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val speaker = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            if (speaker != null) {
                delegate.setPreferredDevice(speaker)
                Log.i(TAG, "Delegate routed to speaker")
            }
        } catch (e: Exception) {
            Log.w(TAG, "forceMediaToSpeaker failed: ${e.message}")
        }
    }

    private fun clearForcedRouting() {
        try {
            delegate.setPreferredDevice(null)
        } catch (_: Exception) {}
    }

    fun attachToPlayer(player: Player) {
        attachedPlayer = player
    }

    fun detachFromPlayer() {
        attachedPlayer = null
    }
}