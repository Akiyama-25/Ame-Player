package Akari.NCM.player.core.eq

import java.nio.ByteBuffer
import kotlin.math.abs

object NativeEqBridge {
    val isNativeLoaded: Boolean = runCatching {
        System.loadLibrary("decent_usb_audio")
    }.isSuccess

    @JvmStatic
    external fun nativeUpdateGlobalEqConfig(
        enabled: Boolean,
        preampDb: Double,
        types: IntArray,
        fcs: DoubleArray,
        gains: DoubleArray,
        qs: DoubleArray
    )

    @JvmStatic
    external fun nativeCreateInstance(): Long

    @JvmStatic
    external fun nativeConfigureInstance(
        handle: Long,
        sampleRate: Int,
        channels: Int,
        encoding: Int
    )

    @JvmStatic
    external fun nativeResetInstance(handle: Long)

    @JvmStatic
    external fun nativeProcessDirectBuffer(
        handle: Long,
        input: ByteBuffer,
        output: ByteBuffer,
        byteCount: Int
    ): Boolean

    @JvmStatic
    external fun nativeProcessByteArray(
        handle: Long,
        input: ByteArray,
        output: ByteArray,
        byteCount: Int
    ): Boolean

    @JvmStatic
    external fun nativeDestroyInstance(handle: Long)

    /**
     * Pushes the active EQ configuration to the native DSP engine.
     * Safely no-ops when the native library is unavailable (e.g. in JVM unit tests).
     */
    fun pushGlobalConfig(enabled: Boolean, preampDb: Double, bands: List<EqBand>) {
        if (!isNativeLoaded) return
        val activeBands = if (enabled) {
            bands.filter { it.enabled && abs(it.gainDb) >= 1e-4 && it.fc > 0.0 && it.q > 0.01 }
        } else {
            emptyList()
        }
        val effectiveEnabled = enabled && (activeBands.isNotEmpty() || abs(preampDb) >= 1e-4)
        val types = IntArray(activeBands.size) { activeBands[it].type.ordinal }
        val fcs = DoubleArray(activeBands.size) { activeBands[it].fc }
        val gains = DoubleArray(activeBands.size) { activeBands[it].gainDb }
        val qs = DoubleArray(activeBands.size) { activeBands[it].q }
        nativeUpdateGlobalEqConfig(effectiveEnabled, preampDb, types, fcs, gains, qs)
    }
}
