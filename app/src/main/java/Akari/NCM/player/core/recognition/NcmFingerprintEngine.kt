package Akari.NCM.player.core.recognition

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 网易云音乐听歌识曲声纹提取引擎（兼容官方 `afp.wasm` / `hyai_1.2.0_client_1.0.0` / `shazam_v2` 协议）。
 *
 * 采用纯 Kotlin 确定性实现，零 WebView / JNI / 外部运行时依赖：
 * 1. 重采样至 8000 Hz 单声道浮点 PCM；
 * 2. 2048 点对称 Hamming 窗 + KISS FFT (radix-4/2)，帧移 160 (20ms)；
 * 3. musl `logf` 对数幅度谱 + 均值归一化；
 * 4. 3x3 局部极大值（含相邻帧跳过特性）+ ±10/±5 干扰滤波 + ±30/±8 竞争抑制；
 * 5. 按官方头结构序列化 + zlib(level=6) 压缩 + AES-128-ECB 加密 + Base64 编码；
 * 6. 自适应服务端合法时长桶（2, 3, 4, 6, 9, 12, 15s，容差 ±1s），支持任意 1.5s~15s 裁剪音频稳定命中。
 */
object NcmFingerprintEngine {

    const val FINGERPRINT_SAMPLE_RATE = 8000
    const val DEFAULT_CLIP_SECONDS = 6
    const val MAX_USER_TRIM_SECONDS = 15.0

    private const val FFT_LEN = 2048
    private const val HOP_LEN = 160
    private const val SPEC_BINS = 1025 // FFT_LEN / 2 + 1
    private const val FREQ_LO_BIN = 25 // 100 Hz / 3.90625 Hz
    private const val FREQ_HI_BIN = 1024 // 4000 Hz (exclusive)
    private const val BAND_BINS = FREQ_HI_BIN - FREQ_LO_BIN // 999
    private const val NMS_FREQ_RAD = 30
    private const val NMS_TIME_RAD = 8
    private const val FILTER_FREQ = 10
    private const val FILTER_TIME = 5

    private const val VER_STR = "hyai_1.2.0_client_1.0.0"
    private const val AES_KEY = "4B97221F27F02907"

    private val ADAPTIVE_BUCKETS = intArrayOf(2, 3, 4, 6, 9, 12, 15)
    private const val ADAPTIVE_TOLERANCE = 1.0
    private const val ADAPTIVE_MIN_SECONDS = 1.0
    private const val ADAPTIVE_MAX_SECONDS = 16.0

    enum class AdaptiveAction { KEEP, PAD, TRUNCATE }

    data class AdaptiveChoice(
        val usedSeconds: Double,
        val formDurationSec: Int,
        val action: AdaptiveAction
    )

    data class AdaptiveFingerprintResult(
        val rawData: String,
        val formDurationSec: Int,
        val usedSeconds: Double,
        val requestedSeconds: Double,
        val action: AdaptiveAction,
        val peakCount: Int
    )

    private data class Peak(
        val bin: Int,
        val frame: Int,
        val value: Float
    )

    private val hammingWindow: FloatArray = FloatArray(FFT_LEN) { i ->
        (0.54 - 0.46 * cos(2.0 * PI * i.toDouble() / (FFT_LEN - 1).toDouble())).toFloat()
    }

    private val fft = KissFft(FFT_LEN)

    /**
     * 根据网易云服务端实测规则，将任意有效时长映射到可被服务端接受的 `(usedSeconds, formDurationSec)`：
     * - `floor(duration)` 必须位于 `{2, 3, 4, 6, 9, 12, 15}`；
     * - 指纹内部嵌入的实际时长需位于 `formDurationSec ± 1.0s` 内；
     * - 落在间隙（如 7~8s, 10~11s, 13~14s）时选取最小调整量，平局优先补零以免裁掉关键旋律。
     */
    fun chooseAdaptiveLength(seconds: Double): AdaptiveChoice {
        require(!seconds.isNaN() && !seconds.isInfinite()) { "无效的音频时长" }
        require(seconds >= ADAPTIVE_MIN_SECONDS) {
            "音频片段过短（至少需要 1.0 秒，建议 3 秒以上）"
        }

        var bestBucket = 0
        var bestDiff = Double.POSITIVE_INFINITY
        for (bucket in ADAPTIVE_BUCKETS) {
            val diff = abs(bucket.toDouble() - seconds)
            if (diff <= ADAPTIVE_TOLERANCE && diff <= bestDiff) {
                bestBucket = bucket
                bestDiff = diff
            }
        }
        if (bestBucket != 0) {
            return AdaptiveChoice(
                usedSeconds = seconds,
                formDurationSec = bestBucket,
                action = AdaptiveAction.KEEP
            )
        }

        if (seconds > ADAPTIVE_MAX_SECONDS) {
            return AdaptiveChoice(
                usedSeconds = ADAPTIVE_MAX_SECONDS,
                formDurationSec = ADAPTIVE_BUCKETS.last(),
                action = AdaptiveAction.TRUNCATE
            )
        }

        var lowerBucket = 0
        var upperBucket = 0
        var lowerTarget = 0.0
        var upperTarget = 0.0
        for (bucket in ADAPTIVE_BUCKETS) {
            if (bucket + ADAPTIVE_TOLERANCE < seconds) {
                lowerBucket = bucket
                lowerTarget = bucket + ADAPTIVE_TOLERANCE
            }
            if (bucket - ADAPTIVE_TOLERANCE > seconds && upperBucket == 0) {
                upperBucket = bucket
                upperTarget = bucket - ADAPTIVE_TOLERANCE
            }
        }
        if (lowerBucket == 0 || upperBucket == 0) {
            return AdaptiveChoice(
                usedSeconds = ADAPTIVE_MAX_SECONDS,
                formDurationSec = ADAPTIVE_BUCKETS.last(),
                action = AdaptiveAction.TRUNCATE
            )
        }
        return if (upperTarget - seconds <= seconds - lowerTarget) {
            AdaptiveChoice(
                usedSeconds = upperTarget,
                formDurationSec = upperBucket,
                action = AdaptiveAction.PAD
            )
        } else {
            AdaptiveChoice(
                usedSeconds = lowerTarget,
                formDurationSec = lowerBucket,
                action = AdaptiveAction.TRUNCATE
            )
        }
    }

    /**
     * 对单声道浮点 PCM 数据计算自适应声纹（支持 1.0s ~ 16.0s 任意长度）。
     *
     * @param pcm 单声道归一化浮点采样（[-1f, 1f]）
     * @param sampleRate 输入采样率（Hz）
     * @param offsetSec 起始偏移（秒）
     * @param durationSec 截取时长（秒）；<= 0 表示使用从 offsetSec 起的全部音频（上限 16s）
     */
    fun fingerprintAdaptive(
        pcm: FloatArray,
        sampleRate: Int,
        offsetSec: Double = 0.0,
        durationSec: Double = 0.0
    ): AdaptiveFingerprintResult {
        require(sampleRate > 0) { "无效的采样率: $sampleRate" }
        require(!offsetSec.isNaN() && !offsetSec.isInfinite() && offsetSec >= 0.0) { "无效的起始偏移" }
        val startSample = offsetSec * sampleRate.toDouble()
        require(startSample < pcm.size.toDouble()) { "起始位置超出音频长度" }

        val availableSec = (pcm.size.toDouble() - startSample) / sampleRate.toDouble()
        val requestedSec = if (durationSec <= 0.0 || durationSec > availableSec) {
            availableSec
        } else {
            durationSec
        }

        val choice = chooseAdaptiveLength(requestedSec)
        val sampleCount = (choice.usedSeconds * FINGERPRINT_SAMPLE_RATE).roundToInt()
        require(sampleCount >= FFT_LEN) { "音频采样点不足: $sampleCount" }

        val resampled = resampleAt(pcm, sampleRate, offsetSec, sampleCount)
        val (encrypted, peakCount) = fingerprintRawSamples(resampled)
        val encoded = Base64.getEncoder().encodeToString(encrypted)

        return AdaptiveFingerprintResult(
            rawData = encoded,
            formDurationSec = choice.formDurationSec,
            usedSeconds = sampleCount.toDouble() / FINGERPRINT_SAMPLE_RATE.toDouble(),
            requestedSeconds = requestedSec,
            action = choice.action,
            peakCount = peakCount
        )
    }

    /**
     * 固定 6 秒声纹计算（与官方浏览器扩展默认行为一致）。
     */
    fun fingerprintFixed6s(
        pcm: FloatArray,
        sampleRate: Int,
        offsetSec: Double = 0.0
    ): String {
        require(sampleRate > 0) { "无效的采样率: $sampleRate" }
        require(!offsetSec.isNaN() && !offsetSec.isInfinite() && offsetSec >= 0.0) { "无效的起始偏移" }
        val n = FINGERPRINT_SAMPLE_RATE * DEFAULT_CLIP_SECONDS
        val step = sampleRate.toDouble() / FINGERPRINT_SAMPLE_RATE.toDouble()
        val start = offsetSec * sampleRate.toDouble()
        val last = start + (n - 1).toDouble() * step
        require(last < pcm.size.toDouble()) {
            "音频长度不足 6 秒"
        }
        val resampled = resampleAt(pcm, sampleRate, offsetSec, n)
        val (encrypted, _) = fingerprintRawSamples(resampled)
        return Base64.getEncoder().encodeToString(encrypted)
    }

    internal fun resampleAt(
        pcm: FloatArray,
        sampleRate: Int,
        offsetSec: Double,
        outputSamples: Int
    ): FloatArray {
        if (outputSamples <= 0) return FloatArray(0)
        val out = FloatArray(outputSamples)
        if (sampleRate <= 0 || pcm.isEmpty()) return out

        val start = offsetSec * sampleRate.toDouble()
        val step = sampleRate.toDouble() / FINGERPRINT_SAMPLE_RATE.toDouble()
        for (i in 0 until outputSamples) {
            val pos = start + i.toDouble() * step
            val k = pos.toInt()
            if (k < 0 || k >= pcm.size) break
            val frac = (pos - k.toDouble()).toFloat()
            out[i] = if (frac == 0f || k + 1 >= pcm.size) {
                pcm[k]
            } else {
                pcm[k] * (1f - frac) + pcm[k + 1] * frac
            }
        }
        return out
    }

    private fun fingerprintRawSamples(pcm8k: FloatArray): Pair<ByteArray, Int> {
        require(pcm8k.size >= FFT_LEN) { "8kHz PCM 长度不足一帧 FFT ($FFT_LEN)" }
        val frames = 1 + (pcm8k.size - FFT_LEN) / HOP_LEN
        val spec = computePowerSpectrogram(pcm8k, frames)
        val peaks = extractPeaks(spec, frames)
        val durationSec = pcm8k.size.toFloat() / FINGERPRINT_SAMPLE_RATE.toFloat()
        val plaintext = buildPlaintext(peaks, durationSec)
        val encrypted = encryptFingerprint(plaintext)
        return encrypted to peaks.size
    }

    private fun computePowerSpectrogram(pcm8k: FloatArray, frames: Int): FloatArray {
        val spec = FloatArray(frames * SPEC_BINS)
        val inRe = FloatArray(FFT_LEN)
        val inIm = FloatArray(FFT_LEN)
        val outRe = FloatArray(FFT_LEN)
        val outIm = FloatArray(FFT_LEN)

        for (f in 0 until frames) {
            val base = f * HOP_LEN
            for (i in 0 until FFT_LEN) {
                inRe[i] = pcm8k[base + i] * hammingWindow[i]
                inIm[i] = 0f
            }
            fft.exec(outRe, outIm, inRe, inIm)
            val specOff = f * SPEC_BINS
            for (b in 0 until SPEC_BINS) {
                val re = outRe[b]
                val im = outIm[b]
                spec[specOff + b] = re * re + im * im
            }
        }
        return spec
    }

    private fun extractPeaks(spec: FloatArray, frames: Int): List<Peak> {
        val mat = FloatArray(BAND_BINS * frames)
        var idx = 0
        for (b in 0 until BAND_BINS) {
            val off = b + FREQ_LO_BIN
            for (f in 0 until frames) {
                mat[idx++] = sqrt(spec[f * SPEC_BINS + off].toDouble()).toFloat()
            }
        }

        val eps = 1.119209287026024e-06f
        var sum = 0.0
        for (i in mat.indices) {
            val v = if (mat[i] < eps) eps else mat[i]
            val l = logf32(v)
            mat[i] = l
            sum += l.toDouble()
        }
        val mean = (sum / mat.size.toDouble()).toFloat()
        for (i in mat.indices) {
            mat[i] = mat[i] - mean
        }

        // 1. 3x3 局部极大值（与 afp.wasm 一致：命中峰值后时间轴步进 +2）
        val candidates = ArrayList<Peak>(frames * 2)
        for (b in 0 until BAND_BINS) {
            val b0 = (b - 1).coerceAtLeast(0)
            val b1 = (b + 2).coerceAtMost(BAND_BINS)
            val row = b * frames
            var f = 0
            while (f < frames) {
                val c = mat[row + f]
                val f0 = (f - 1).coerceAtLeast(0)
                val f1 = (f + 2).coerceAtMost(frames)
                var hasLarger = false
                var bb = b0
                while (bb < b1 && !hasLarger) {
                    val r = bb * frames
                    var ff = f0
                    while (ff < f1) {
                        if (mat[r + ff] > c) {
                            hasLarger = true
                            break
                        }
                        ff++
                    }
                    bb++
                }
                if (!hasLarger) {
                    candidates.add(Peak(bin = b, frame = f, value = c))
                    f += 2
                } else {
                    f++
                }
            }
        }

        // 2. 干扰滤波：±10 bin / ±5 frame 邻域均值检查
        val filtered = ArrayList<Peak>(candidates.size)
        for (p in candidates) {
            val c = p.value
            if (c <= 0f) continue
            val b0 = (p.bin - FILTER_FREQ).coerceAtLeast(0)
            val b1 = (p.bin + FILTER_FREQ + 1).coerceAtMost(BAND_BINS)
            val f0 = (p.frame - FILTER_TIME).coerceAtLeast(0)
            val f1 = (p.frame + FILTER_TIME + 1).coerceAtMost(frames)
            var localSum = 0f
            var count = 0
            for (bb in b0 until b1) {
                val r = bb * frames
                for (ff in f0 until f1) {
                    localSum += mat[r + ff]
                    count++
                }
            }
            val m = localSum / count.toFloat()
            if (m > 2f || (c - m) > 1f) {
                filtered.add(p)
            }
        }

        // 3. 竞争极大值抑制：±30 bin / ±8 frame 邻域内不得存在严格更大的值
        val survived = ArrayList<Peak>(filtered.size)
        for (p in filtered) {
            val c = p.value
            val b0 = (p.bin - NMS_FREQ_RAD).coerceAtLeast(0)
            val b1 = (p.bin + NMS_FREQ_RAD + 1).coerceAtMost(BAND_BINS)
            val f0 = (p.frame - NMS_TIME_RAD).coerceAtLeast(0)
            val f1 = (p.frame + NMS_TIME_RAD + 1).coerceAtMost(frames)
            var shadowed = false
            var bb = b0
            while (bb < b1 && !shadowed) {
                val r = bb * frames
                var ff = f0
                while (ff < f1) {
                    if (mat[r + ff] > c) {
                        shadowed = true
                        break
                    }
                    ff++
                }
                bb++
            }
            if (!shadowed) {
                survived.add(Peak(bin = p.bin + FREQ_LO_BIN, frame = p.frame, value = c))
            }
        }

        survived.sortWith(compareBy<Peak> { it.frame }.thenBy { it.bin })
        return survived
    }

    private fun buildPlaintext(peaks: List<Peak>, duration: Float): ByteArray {
        val verBytes = VER_STR.toByteArray(Charsets.US_ASCII)
        val fpverBytes = "FPVER".toByteArray(Charsets.US_ASCII)
        val peakTagBytes = "Peak".toByteArray(Charsets.US_ASCII)
        val totalSize = 4 + verBytes.size + 4 + 4 + 4 +
            fpverBytes.size + 4 + verBytes.size +
            peakTagBytes.size + 4 + peaks.size * 12

        val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(verBytes.size)
        buf.put(verBytes)
        buf.putInt(0)
        buf.putFloat(0f)
        buf.putFloat(duration)
        buf.put(fpverBytes)
        buf.putInt(verBytes.size)
        buf.put(verBytes)
        buf.put(peakTagBytes)
        buf.putInt(peaks.size)
        for (p in peaks) {
            buf.putInt(p.bin)
            buf.putInt(p.frame)
            buf.putFloat(p.value)
        }
        return buf.array()
    }

    private fun encryptFingerprint(plain: ByteArray): ByteArray {
        val compressed = zlibCompress(plain)
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        val keySpec = SecretKeySpec(AES_KEY.toByteArray(Charsets.US_ASCII), "AES")
        cipher.init(Cipher.ENCRYPT_MODE, keySpec)
        return cipher.doFinal(compressed)
    }

    internal fun decryptFingerprintForTest(ciphertext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        val keySpec = SecretKeySpec(AES_KEY.toByteArray(Charsets.US_ASCII), "AES")
        cipher.init(Cipher.DECRYPT_MODE, keySpec)
        val compressed = cipher.doFinal(ciphertext)
        return zlibDecompress(compressed)
    }

    private fun zlibCompress(data: ByteArray): ByteArray {
        val deflater = Deflater(6)
        return try {
            deflater.setInput(data)
            deflater.finish()
            val out = ByteArrayOutputStream(data.size)
            val tmp = ByteArray(4096)
            while (!deflater.finished()) {
                val n = deflater.deflate(tmp)
                if (n > 0) out.write(tmp, 0, n)
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun zlibDecompress(data: ByteArray): ByteArray {
        val inflater = Inflater()
        return try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream(data.size * 2)
            val tmp = ByteArray(4096)
            while (!inflater.finished()) {
                val n = inflater.inflate(tmp)
                if (n > 0) {
                    out.write(tmp, 0, n)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    /**
     * 精确复现 `afp.wasm` 内联的 musl `logf` float32 自然对数函数。
     */
    internal fun logf32(xInput: Float): Float {
        val ln2Hi = 0.6931381225585938f
        val ln2Lo = 9.05800061445916e-06f
        val lg1 = 0.6666666269302368f
        val lg2 = 0.40000972151756287f
        val lg3 = 0.2849878668785095f
        val lg4 = 0.24279078841209412f

        var x = xInput
        var ix = x.toRawBits()
        var k = -127
        val uix = ix.toUInt()
        when {
            uix < 0x00800000u || ix < 0 -> {
                if ((ix shl 1) == 0) return Float.NEGATIVE_INFINITY
                if (ix < 0) return Float.NaN
                k = -152
                x *= 33554432f
                ix = x.toRawBits()
            }
            uix > 0x7f7fffffu -> return x
            ix == 0x3f800000 -> return 0f
        }
        ix += 4913933
        val dk = (k + (ix ushr 23)).toFloat()
        ix = (ix and 0x007fffff) + 0x3f3504f3
        val f = Float.fromBits(ix) - 1f
        val s = f / (f + 2f)
        val z = s * s
        val w = z * z
        val t1 = w * (w * lg4 + lg2)
        val t2 = z * (w * lg3 + lg1)
        val r = t2 + t1
        val hfsq = f * (f * 0.5f)
        var inner = s * (hfsq + r)
        inner = (dk * ln2Lo) + inner
        inner -= hfsq
        inner += f
        return (dk * ln2Hi) + inner
    }

    /**
     * 精确匹配 `afp.wasm` 内联 KISS FFT（radix-4 / radix-2）的正向浮点 FFT。
     */
    private class KissFft(val n: Int) {
        private val factors: IntArray = factor(n)
        private val twRe = FloatArray(n)
        private val twIm = FloatArray(n)

        init {
            val s = 2.0 * PI / n.toDouble()
            for (i in 0 until n) {
                val p = -s * i.toDouble()
                twRe[i] = cos(p).toFloat()
                twIm[i] = sin(p).toFloat()
            }
        }

        private fun factor(nInit: Int): IntArray {
            var remaining = nInit
            val list = ArrayList<Int>(16)
            var p = 4
            val floorSqrt = floor(sqrt(remaining.toDouble())).toInt()
            while (true) {
                while (remaining % p != 0) {
                    p = when (p) {
                        4 -> 2
                        2 -> 3
                        else -> p + 2
                    }
                    if (p > floorSqrt) {
                        p = remaining
                    }
                }
                remaining /= p
                list.add(p)
                list.add(remaining)
                if (remaining <= 1) return list.toIntArray()
            }
        }

        fun exec(outRe: FloatArray, outIm: FloatArray, inRe: FloatArray, inIm: FloatArray) {
            work(outRe, outIm, 0, inRe, inIm, 0, 1, 0)
        }

        private fun work(
            foutRe: FloatArray,
            foutIm: FloatArray,
            foutOff: Int,
            inRe: FloatArray,
            inIm: FloatArray,
            inOff: Int,
            fstride: Int,
            factorIdx: Int
        ) {
            val p = factors[factorIdx]
            val m = factors[factorIdx + 1]
            if (m == 1) {
                var fi = inOff
                for (j in 0 until p) {
                    foutRe[foutOff + j] = inRe[fi]
                    foutIm[foutOff + j] = inIm[fi]
                    fi += fstride
                }
            } else {
                var fi = inOff
                for (j in 0 until p) {
                    work(foutRe, foutIm, foutOff + j * m, inRe, inIm, fi, fstride * p, factorIdx + 2)
                    fi += fstride
                }
            }
            when (p) {
                2 -> bfly2(foutRe, foutIm, foutOff, fstride, m)
                4 -> bfly4(foutRe, foutIm, foutOff, fstride, m)
                else -> error("KissFft unsupported radix: $p")
            }
        }

        private fun bfly2(
            foutRe: FloatArray,
            foutIm: FloatArray,
            off: Int,
            fstride: Int,
            m: Int
        ) {
            var tw = 0
            for (i in 0 until m) {
                val idx0 = off + i
                val idx1 = idx0 + m
                val ar = foutRe[idx1]
                val ai = foutIm[idx1]
                val br = twRe[tw]
                val bi = twIm[tw]
                val tr = ar * br - ai * bi
                val ti = ar * bi + ai * br
                tw += fstride
                foutRe[idx1] = foutRe[idx0] - tr
                foutIm[idx1] = foutIm[idx0] - ti
                foutRe[idx0] = foutRe[idx0] + tr
                foutIm[idx0] = foutIm[idx0] + ti
            }
        }

        private fun bfly4(
            foutRe: FloatArray,
            foutIm: FloatArray,
            off: Int,
            fstride: Int,
            m: Int
        ) {
            var tw1 = 0
            var tw2 = 0
            var tw3 = 0
            val m2 = 2 * m
            val m3 = 3 * m
            for (i in 0 until m) {
                val i0 = off + i
                val i1 = i0 + m
                val i2 = i0 + m2
                val i3 = i0 + m3

                val s0r = foutRe[i1] * twRe[tw1] - foutIm[i1] * twIm[tw1]
                val s0i = foutRe[i1] * twIm[tw1] + foutIm[i1] * twRe[tw1]

                val s1r = foutRe[i2] * twRe[tw2] - foutIm[i2] * twIm[tw2]
                val s1i = foutRe[i2] * twIm[tw2] + foutIm[i2] * twRe[tw2]

                val s2r = foutRe[i3] * twRe[tw3] - foutIm[i3] * twIm[tw3]
                val s2i = foutRe[i3] * twIm[tw3] + foutIm[i3] * twRe[tw3]

                val s5r = foutRe[i0] - s1r
                val s5i = foutIm[i0] - s1i

                val f0r = foutRe[i0] + s1r
                val f0i = foutIm[i0] + s1i

                val s3r = s0r + s2r
                val s3i = s0i + s2i

                val s4r = s0r - s2r
                val s4i = s0i - s2i

                foutRe[i2] = f0r - s3r
                foutIm[i2] = f0i - s3i

                tw1 += fstride
                tw2 += fstride * 2
                tw3 += fstride * 3

                foutRe[i0] = f0r + s3r
                foutIm[i0] = f0i + s3i

                foutRe[i1] = s5r + s4i
                foutIm[i1] = s5i - s4r

                foutRe[i3] = s5r - s4i
                foutIm[i3] = s5i + s4r
            }
        }
    }
}
