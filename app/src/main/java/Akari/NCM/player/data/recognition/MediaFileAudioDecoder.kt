package Akari.NCM.player.data.recognition

import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.recognition.DecodedAudioClip
import Akari.NCM.player.core.recognition.TrimmedMediaInfo
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 本地音频 / 视频文件检查与区间解码器。
 *
 * 使用 Android 原生 `MediaExtractor` + `MediaCodec`，统一支持：
 * - 音频格式：MP3 / FLAC / WAV / M4A / AAC / OGG / Opus 等；
 * - 视频格式：MP4 / MKV / WebM / MOV / 3GP 等（自动提取其中的主音轨）；
 * - 精准按 `[startMs, endMs]`（最长 15 秒）解码为单声道浮点 PCM 供声纹引擎使用。
 */
object MediaFileAudioDecoder {

    private const val TAG = "AME_MEDIA_DECODER"
    const val MAX_TRIM_DURATION_MS = 15_000L
    const val MIN_TRIM_DURATION_MS = 1_500L
    private const val WAVEFORM_BARS = 96

    /**
     * 读取选中音频或视频文件的元信息（时长、采样率、声道数、是否为视频）并生成归一化波形预览数组。
     */
    suspend fun inspectMediaFile(context: Context, uri: Uri): TrimmedMediaInfo = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(context, uri)
        val mimeType = context.contentResolver.getType(uri).orEmpty()
        var isVideo = mimeType.startsWith("video/", ignoreCase = true)

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val trackMime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (trackMime.startsWith("video/", ignoreCase = true)) {
                    isVideo = true
                }
                if (audioTrackIndex == -1 && trackMime.startsWith("audio/", ignoreCase = true)) {
                    audioTrackIndex = i
                    audioFormat = fmt
                }
            }
            if (audioTrackIndex == -1 || audioFormat == null) {
                throw IllegalStateException("所选文件中未找到可识别的音轨")
            }

            val sampleRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                44100
            }
            val channelCount = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                2
            }

            var durationMs = if (audioFormat.containsKey(MediaFormat.KEY_DURATION)) {
                audioFormat.getLong(MediaFormat.KEY_DURATION) / 1000L
            } else {
                0L
            }
            if (durationMs <= 0L) {
                durationMs = probeDurationWithRetriever(context, uri)
            }
            if (durationMs <= 0L) {
                throw IllegalStateException("无法获取该媒体文件的有效时长")
            }

            extractor.selectTrack(audioTrackIndex)
            val waveform = buildSparseWaveformPreview(extractor, audioFormat, durationMs)

            TrimmedMediaInfo(
                uri = uri.toString(),
                displayName = displayName,
                mimeType = mimeType.ifBlank { audioFormat.getString(MediaFormat.KEY_MIME).orEmpty() },
                isVideo = isVideo,
                durationMs = durationMs,
                sampleRate = sampleRate,
                channelCount = channelCount,
                waveformAmplitudes = waveform
            )
        } finally {
            runCatching { extractor.release() }
        }
    }

    /**
     * 解码指定区间 `[startMs, endMs]` 的音频轨道为单声道浮点 PCM（自动限制区间 <= 15 秒）。
     */
    suspend fun decodeTrimmedSegment(
        context: Context,
        uri: Uri,
        startMs: Long,
        endMs: Long
    ): DecodedAudioClip = withContext(Dispatchers.IO) {
        val safeStartMs = startMs.coerceAtLeast(0L)
        val clampedEndMs = endMs.coerceAtMost(safeStartMs + MAX_TRIM_DURATION_MS)
        require(clampedEndMs - safeStartMs >= 1_000L) {
            "裁剪区间至少需要 1 秒以上"
        }

        val startUs = safeStartMs * 1000L
        val endUs = clampedEndMs * 1000L
        val targetDurationSec = (clampedEndMs - safeStartMs).toDouble() / 1000.0

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/", ignoreCase = true)) {
                    audioTrackIndex = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackIndex == -1 || audioFormat == null) {
                throw IllegalStateException("所选文件中未找到音轨")
            }

            val mime = audioFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalStateException("未知的音频编码格式")
            var sampleRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                44100
            }
            var channelCount = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                2
            }
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                audioFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)
            ) {
                pcmEncoding = audioFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
            }

            extractor.selectTrack(audioTrackIndex)
            if (startUs > 0L) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(audioFormat, null, null, 0)
            decoder.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            // 预分配略大于目标长度的缓冲，并在采样率变化时自动扩容
            var targetMaxSamples = ((targetDurationSec + 0.5) * sampleRate).toInt().coerceAtLeast(sampleRate * 2)
            var hardCapSamples = ((MAX_TRIM_DURATION_MS / 1000.0 + 1.5) * sampleRate).toInt()
            val collector = FloatArrayCollector(targetMaxSamples)

            while (!outputDone) {
                coroutineContext.ensureActive()

                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(
                                    inIdx,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                val ptsUs = extractor.sampleTime
                                decoder.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                                extractor.advance()
                                // 稍微多送 0.5s 数据以防 B 帧/解码延迟导致末尾被截断
                                if (ptsUs > endUs + 500_000L) {
                                    inputDone = true
                                    val eosIdx = decoder.dequeueInputBuffer(10_000L)
                                    if (eosIdx >= 0) {
                                        decoder.queueInputBuffer(
                                            eosIdx,
                                            0,
                                            0,
                                            0L,
                                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                val outIdx = decoder.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFormat = decoder.outputFormat
                        if (newFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = newFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (newFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = newFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                            newFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)
                        ) {
                            pcmEncoding = newFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                        targetMaxSamples = ((targetDurationSec + 0.25) * sampleRate).toInt().coerceAtLeast(sampleRate)
                        hardCapSamples = ((MAX_TRIM_DURATION_MS / 1000.0 + 1.5) * sampleRate).toInt()
                    }
                    outIdx >= 0 -> {
                        val outBuf = decoder.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)

                            val bytesPerSample = when (pcmEncoding) {
                                AudioFormat.ENCODING_PCM_FLOAT -> 4
                                AudioFormat.ENCODING_PCM_8BIT -> 1
                                else -> 2
                            }
                            val frameBytes = bytesPerSample * channelCount.coerceAtLeast(1)
                            val frameCount = bufferInfo.size / frameBytes
                            val frameDurationUs = if (sampleRate > 0) {
                                (frameCount * 1_000_000L) / sampleRate
                            } else {
                                0L
                            }
                            val bufStartUs = bufferInfo.presentationTimeUs
                            val bufEndUs = bufStartUs + frameDurationUs

                            if (bufEndUs >= startUs && bufStartUs <= endUs && frameCount > 0) {
                                val skipFrames = if (bufStartUs < startUs && sampleRate > 0) {
                                    (((startUs - bufStartUs) * sampleRate) / 1_000_000L)
                                        .toInt()
                                        .coerceIn(0, frameCount)
                                } else {
                                    0
                                }
                                val takeUntilFrame = if (bufEndUs > endUs && sampleRate > 0) {
                                    (((endUs - bufStartUs) * sampleRate) / 1_000_000L)
                                        .toInt()
                                        .coerceIn(skipFrames, frameCount)
                                } else {
                                    frameCount
                                }
                                if (takeUntilFrame > skipFrames) {
                                    appendMonoSamples(
                                        buf = outBuf,
                                        offset = bufferInfo.offset,
                                        pcmEncoding = pcmEncoding,
                                        channelCount = channelCount.coerceAtLeast(1),
                                        startFrame = skipFrames,
                                        endFrame = takeUntilFrame,
                                        collector = collector,
                                        maxTotalSamples = hardCapSamples
                                    )
                                }
                            }

                            if (bufStartUs > endUs || collector.size >= hardCapSamples) {
                                outputDone = true
                            }
                        }

                        decoder.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            val pcm = collector.toFloatArray()
            val actualDuration = pcm.size.toDouble() / sampleRate.toDouble()
            AppLogger.i(
                TAG,
                "Decoded segment [${safeStartMs}ms..${clampedEndMs}ms] -> samples=${pcm.size}, sr=$sampleRate, actual=${"%.2f".format(actualDuration)}s"
            )
            if (pcm.isEmpty() || actualDuration < 1.0) {
                throw IllegalStateException("所选区间的有效音频不足 1 秒，请重新调整裁剪范围")
            }
            DecodedAudioClip(
                pcm = pcm,
                sampleRate = sampleRate,
                durationSec = actualDuration
            )
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun appendMonoSamples(
        buf: ByteBuffer,
        offset: Int,
        pcmEncoding: Int,
        channelCount: Int,
        startFrame: Int,
        endFrame: Int,
        collector: FloatArrayCollector,
        maxTotalSamples: Int
    ) {
        val dup = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val invChannels = 1f / channelCount.toFloat()
        when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                var pos = offset + startFrame * channelCount * 4
                for (f in startFrame until endFrame) {
                    if (collector.size >= maxTotalSamples) break
                    var acc = 0f
                    for (c in 0 until channelCount) {
                        acc += dup.getFloat(pos)
                        pos += 4
                    }
                    collector.add((acc * invChannels).coerceIn(-1f, 1f))
                }
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                var pos = offset + startFrame * channelCount
                for (f in startFrame until endFrame) {
                    if (collector.size >= maxTotalSamples) break
                    var acc = 0f
                    for (c in 0 until channelCount) {
                        val u8 = dup.get(pos).toInt() and 0xFF
                        acc += (u8 - 128) / 128f
                        pos++
                    }
                    collector.add((acc * invChannels).coerceIn(-1f, 1f))
                }
            }
            else -> { // ENCODING_PCM_16BIT
                var pos = offset + startFrame * channelCount * 2
                for (f in startFrame until endFrame) {
                    if (collector.size >= maxTotalSamples) break
                    var acc = 0f
                    for (c in 0 until channelCount) {
                        acc += dup.getShort(pos).toFloat() / 32768f
                        pos += 2
                    }
                    collector.add((acc * invChannels).coerceIn(-1f, 1f))
                }
            }
        }
    }

    /**
     * 快速生成归一化波形包络（供裁剪时间轴绘制）。
     * 采用稀疏定点抽样 + 超时保护，确保数百 MB 的长视频也能在几百毫秒内完成加载。
     */
    private fun buildSparseWaveformPreview(
        extractor: MediaExtractor,
        audioFormat: MediaFormat,
        durationMs: Long
    ): List<Float> {
        val probeCount = 48
        val rawProbes = FloatArray(probeCount)
        val startWallMs = System.currentTimeMillis()
        val mime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty()

        var decodedAny = false
        var codec: MediaCodec? = null
        try {
            if (mime.isNotBlank()) {
                val decoder = MediaCodec.createDecoderByType(mime)
                codec = decoder
                decoder.configure(audioFormat, null, null, 0)
                decoder.start()

                val bufferInfo = MediaCodec.BufferInfo()
                val durationUs = durationMs * 1000L

                for (p in 0 until probeCount) {
                    // 安全超时保护（900ms），避免极慢的容器 seek 阻塞用户
                    if (System.currentTimeMillis() - startWallMs > 900L) {
                        for (rem in p until probeCount) {
                            rawProbes[rem] = rawProbes[(p - 1).coerceAtLeast(0)]
                        }
                        break
                    }
                    val targetUs = ((p + 0.5) / probeCount.toDouble() * durationUs.toDouble()).toLong()
                    extractor.seekTo(targetUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    decoder.flush()

                    var rmsSum = 0.0
                    var rmsCount = 0
                    for (step in 0 until 4) {
                        val inIdx = decoder.dequeueInputBuffer(5_000L)
                        if (inIdx >= 0) {
                            val inBuf = decoder.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                val size = extractor.readSampleData(inBuf, 0)
                                if (size > 0) {
                                    decoder.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                                    extractor.advance()
                                } else {
                                    decoder.queueInputBuffer(inIdx, 0, 0, 0, 0)
                                }
                            }
                        }
                        val outIdx = decoder.dequeueOutputBuffer(bufferInfo, 5_000L)
                        if (outIdx >= 0) {
                            val outBuf = decoder.getOutputBuffer(outIdx)
                            if (outBuf != null && bufferInfo.size >= 2) {
                                val dup = outBuf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                                val limit = bufferInfo.offset + bufferInfo.size
                                var pos = bufferInfo.offset
                                while (pos + 1 < limit) {
                                    val s = dup.getShort(pos).toFloat() / 32768f
                                    rmsSum += (s * s).toDouble()
                                    rmsCount++
                                    pos += 2
                                }
                            }
                            decoder.releaseOutputBuffer(outIdx, false)
                            if (rmsCount >= 512) break
                        }
                    }
                    if (rmsCount > 0) {
                        decodedAny = true
                        rawProbes[p] = sqrt(rmsSum / rmsCount.toDouble()).toFloat()
                    }
                }
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "Sparse waveform decode fallback: ${e.message}")
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
        }

        if (!decodedAny) {
            // 回退到基于数据包大小的快速包络估算
            val durationUs = (durationMs * 1000L).coerceAtLeast(1L)
            val tmpBuf = ByteBuffer.allocate(65536)
            for (p in 0 until probeCount) {
                val targetUs = ((p + 0.5) / probeCount.toDouble() * durationUs.toDouble()).toLong()
                extractor.seekTo(targetUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                val size = extractor.readSampleData(tmpBuf, 0)
                rawProbes[p] = if (size > 0) size.toFloat() else 0f
            }
        }

        val maxAmp = rawProbes.maxOrNull()?.takeIf { it > 1e-6f } ?: 1f
        val normalized = FloatArray(probeCount) { i ->
            (rawProbes[i] / maxAmp).coerceIn(0.08f, 1.0f)
        }

        // 线性插值到 WAVEFORM_BARS 根柱子
        return List(WAVEFORM_BARS) { idx ->
            val pos = idx.toFloat() * (probeCount - 1).toFloat() / (WAVEFORM_BARS - 1).toFloat()
            val lo = pos.toInt().coerceIn(0, probeCount - 1)
            val hi = min(lo + 1, probeCount - 1)
            val frac = pos - lo
            val v = normalized[lo] * (1f - frac) + normalized[hi] * frac
            max(0.08f, min(1.0f, v))
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "未知媒体文件" } ?: "未知媒体文件"
    }

    private fun probeDurationWithRetriever(context: Context, uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private class FloatArrayCollector(initialCapacity: Int) {
        private var data = FloatArray(initialCapacity.coerceAtLeast(4096))
        var size: Int = 0
            private set

        fun add(value: Float) {
            if (size >= data.size) {
                data = data.copyOf(data.size * 2)
            }
            data[size++] = value
        }

        fun toFloatArray(): FloatArray = data.copyOf(size)
    }
}

/**
 * 裁剪区间约束与辅助计算（纯函数，便于单元测试覆盖）
 */
object AudioTrimRangeHelper {
    const val MIN_DURATION_MS = MediaFileAudioDecoder.MIN_TRIM_DURATION_MS
    const val MAX_DURATION_MS = MediaFileAudioDecoder.MAX_TRIM_DURATION_MS

    /**
     * 计算加载文件后的默认裁剪区间：不超过总时长，也不超过 15 秒（优先取前 10 秒或总时长）。
     */
    fun defaultRange(totalDurationMs: Long): Pair<Long, Long> {
        val safeTotal = totalDurationMs.coerceAtLeast(0L)
        if (safeTotal <= MAX_DURATION_MS) return 0L to safeTotal
        return 0L to min(safeTotal, 10_000L)
    }

    /**
     * 拖动起点手柄时的边界约束：保证最短时长 >= minDuration 且区间长度 <= 15 秒。
     */
    fun adjustStart(
        newStartMs: Long,
        currentEndMs: Long,
        totalDurationMs: Long
    ): Pair<Long, Long> {
        val safeTotal = totalDurationMs.coerceAtLeast(0L)
        val minLen = min(MIN_DURATION_MS, safeTotal)
        var start = newStartMs.coerceIn(0L, (safeTotal - minLen).coerceAtLeast(0L))
        var end = currentEndMs.coerceIn(start + minLen, safeTotal)
        if (end - start > MAX_DURATION_MS) {
            end = (start + MAX_DURATION_MS).coerceAtMost(safeTotal)
        }
        start = start.coerceAtMost((end - minLen).coerceAtLeast(0L))
        return start to end
    }

    /**
     * 拖动终点手柄时的边界约束：保证最短时长 >= minDuration 且区间长度 <= 15 秒。
     */
    fun adjustEnd(
        currentStartMs: Long,
        newEndMs: Long,
        totalDurationMs: Long
    ): Pair<Long, Long> {
        val safeTotal = totalDurationMs.coerceAtLeast(0L)
        val minLen = min(MIN_DURATION_MS, safeTotal)
        var end = newEndMs.coerceIn(minLen, safeTotal)
        var start = currentStartMs.coerceIn(0L, (end - minLen).coerceAtLeast(0L))
        if (end - start > MAX_DURATION_MS) {
            start = (end - MAX_DURATION_MS).coerceAtLeast(0L)
        }
        return start to end
    }

    /**
     * 整体平移裁剪窗口（保持当前窗口长度不变）。
     */
    fun shiftWindow(
        currentStartMs: Long,
        currentEndMs: Long,
        deltaMs: Long,
        totalDurationMs: Long
    ): Pair<Long, Long> {
        val safeTotal = totalDurationMs.coerceAtLeast(0L)
        val windowLen = (currentEndMs - currentStartMs)
            .coerceIn(min(MIN_DURATION_MS, safeTotal), min(MAX_DURATION_MS, safeTotal))
        val maxStart = (safeTotal - windowLen).coerceAtLeast(0L)
        val newStart = (currentStartMs + deltaMs).coerceIn(0L, maxStart)
        return newStart to (newStart + windowLen).coerceAtMost(safeTotal)
    }

    /**
     * 按期望长度调整窗口（保持起点优先，超出末尾时向左回退），保证长度 <= 15 秒。
     */
    fun setWindowDuration(
        currentStartMs: Long,
        desiredDurationMs: Long,
        totalDurationMs: Long
    ): Pair<Long, Long> {
        val safeTotal = totalDurationMs.coerceAtLeast(0L)
        val clampedLen = desiredDurationMs.coerceIn(
            min(MIN_DURATION_MS, safeTotal),
            min(MAX_DURATION_MS, safeTotal)
        )
        val maxStart = (safeTotal - clampedLen).coerceAtLeast(0L)
        val start = currentStartMs.coerceIn(0L, maxStart)
        return start to (start + clampedLen).coerceAtMost(safeTotal)
    }

    fun formatTimestamp(ms: Long, showTenths: Boolean = true): String {
        val safeMs = abs(ms)
        val totalSeconds = safeMs / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        val tenths = (safeMs % 1000L) / 100L
        return if (showTenths) {
            "%02d:%02d.%d".format(minutes, seconds, tenths)
        } else {
            "%02d:%02d".format(minutes, seconds)
        }
    }
}
