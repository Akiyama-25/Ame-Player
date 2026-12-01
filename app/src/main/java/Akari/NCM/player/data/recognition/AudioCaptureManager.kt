package Akari.NCM.player.data.recognition

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.recognition.AudioMatchApiResult
import Akari.NCM.player.core.recognition.AudioRecognitionSource
import Akari.NCM.player.core.recognition.NcmFingerprintEngine
import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 实时音频采集状态快照（供 Compose 动效与进度指示器展示）
 */
data class LiveCaptureProgress(
    val elapsedSec: Float = 0f,
    val maxDurationSec: Float = 15f,
    val level: Float = 0f,
    val waveformBars: List<Float> = List(24) { 0.08f },
    val attemptCount: Int = 0,
    val statusText: String = "正在聆听..."
)

/**
 * 原生实时音频采集与渐进式识别管理器。
 *
 * - 支持麦克风环境音（`AudioSource.MIC`）与设备内播放音频（Android 10+ `AudioPlaybackCapture`）；
 * - 全部 PCM 仅驻留内存，绝不落盘；
 * - 按网易云服务端合法时长桶（3s / 6s / 9s / 12s / 15s）渐进式发起指纹比对，命中即停。
 */
object AudioCaptureManager {

    private const val TAG = "AME_AUDIO_CAPTURE"
    private const val MAX_CAPTURE_SECONDS = 15.2f
    private val PROGRESSIVE_CHECKPOINTS_SEC = floatArrayOf(3.0f, 6.0f, 9.0f, 12.0f, 15.0f)
    private val SAMPLE_RATE_CANDIDATES = intArrayOf(48000, 16000, 44100)
    private const val WAVEFORM_BAR_COUNT = 24

    /**
     * 启动一次实时采集与渐进式识曲，直至命中歌曲、达到 15 秒上限或协程被取消。
     */
    suspend fun captureAndRecognize(
        source: AudioRecognitionSource,
        ncmApi: NcmApi,
        mediaProjection: MediaProjection? = null,
        onProgress: (LiveCaptureProgress) -> Unit
    ): AudioMatchApiResult = withContext(Dispatchers.IO) {
        val (audioRecord, sampleRate) = createAudioRecord(source, mediaProjection)
            ?: return@withContext AudioMatchApiResult(
                httpStatus = -1,
                apiCode = -1,
                message = when (source) {
                    AudioRecognitionSource.MICROPHONE -> "无法初始化麦克风录音，请确认权限或检查其他应用是否正在占用麦克风"
                    AudioRecognitionSource.INTERNAL_PLAYBACK -> "无法初始化设备内录，请确认系统版本为 Android 10 及以上并已授予音频捕获权限"
                    AudioRecognitionSource.MEDIA_FILE -> "不支持的实时采集模式"
                }
            )

        val maxSamples = (sampleRate * (MAX_CAPTURE_SECONDS + 0.5f)).toInt()
        val pcmBuffer = FloatArray(maxSamples)
        var collectedSamples = 0

        val sessionId = UUID.randomUUID().toString()
        val matchedResult = AtomicReference<AudioMatchApiResult?>(null)
        val lastApiResult = AtomicReference<AudioMatchApiResult?>(null)
        val foundMatch = AtomicBoolean(false)
        val attemptCounter = AtomicInteger(0)
        val activeJobs = mutableListOf<Job>()
        val scope = CoroutineScope(coroutineContext)

        val bars = FloatArray(WAVEFORM_BAR_COUNT) { 0.08f }
        var barWriteIdx = 0
        var smoothedLevel = 0f
        var nextCheckpointIdx = 0

        val readChunk = ShortArray(sampleRate / 20) // ~50ms per read chunk

        try {
            audioRecord.startRecording()
            if (audioRecord.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                return@withContext AudioMatchApiResult(
                    httpStatus = -1,
                    apiCode = -1,
                    message = "启动音频采集失败，请重试"
                )
            }

            AppLogger.i(TAG, "Started live capture source=$source sampleRate=$sampleRate")

            while (isActive && !foundMatch.get() && collectedSamples < maxSamples) {
                val readCount = audioRecord.read(readChunk, 0, readChunk.size)
                if (readCount < 0) {
                    AppLogger.w(TAG, "AudioRecord.read returned error=$readCount")
                    break
                }
                if (readCount == 0) continue

                var sumSq = 0.0
                val copyCount = min(readCount, maxSamples - collectedSamples)
                for (i in 0 until copyCount) {
                    val sample = readChunk[i].toFloat() / 32768f
                    pcmBuffer[collectedSamples + i] = sample
                    sumSq += (sample * sample).toDouble()
                }
                collectedSamples += copyCount

                val rms = sqrt(sumSq / copyCount.coerceAtLeast(1).toDouble()).toFloat()
                // 视觉增益映射：让日常音量在 0.08..1.0 之间有自然呼吸感
                val visualLevel = (rms * 4.5f).coerceIn(0.06f, 1.0f)
                smoothedLevel = smoothedLevel * 0.65f + visualLevel * 0.35f
                bars[barWriteIdx % WAVEFORM_BAR_COUNT] = smoothedLevel
                barWriteIdx++

                val orderedBars = List(WAVEFORM_BAR_COUNT) { idx ->
                    bars[(barWriteIdx + idx) % WAVEFORM_BAR_COUNT]
                }
                val elapsedSec = collectedSamples.toFloat() / sampleRate.toFloat()
                val attempts = attemptCounter.get()
                val statusText = when {
                    attempts > 0 -> "正在聆听并进行第 $attempts 次声纹比对..."
                    source == AudioRecognitionSource.INTERNAL_PLAYBACK -> "正在捕获设备内播放音频..."
                    else -> "正在聆听周围环境音乐..."
                }
                onProgress(
                    LiveCaptureProgress(
                        elapsedSec = elapsedSec.coerceAtMost(15f),
                        maxDurationSec = 15f,
                        level = smoothedLevel,
                        waveformBars = orderedBars,
                        attemptCount = attempts,
                        statusText = statusText
                    )
                )

                // 渐进式识别触发点：3s -> 6s -> 9s -> 12s -> 15s
                if (nextCheckpointIdx < PROGRESSIVE_CHECKPOINTS_SEC.size &&
                    elapsedSec >= PROGRESSIVE_CHECKPOINTS_SEC[nextCheckpointIdx]
                ) {
                    val checkpointSec = PROGRESSIVE_CHECKPOINTS_SEC[nextCheckpointIdx]
                    nextCheckpointIdx++
                    val snapshotLen = collectedSamples
                    val snapshot = pcmBuffer.copyOf(snapshotLen)
                    val attemptNum = attemptCounter.incrementAndGet()

                    val job = scope.launch(Dispatchers.IO) {
                        try {
                            val fpResult = NcmFingerprintEngine.fingerprintAdaptive(
                                pcm = snapshot,
                                sampleRate = sampleRate,
                                offsetSec = 0.0,
                                durationSec = checkpointSec.toDouble()
                            )
                            val apiResult = ncmApi.recognizeAudio(
                                rawData = fpResult.rawData,
                                durationSec = fpResult.formDurationSec,
                                sessionId = sessionId,
                                times = attemptNum
                            )
                            lastApiResult.set(apiResult)
                            if (apiResult.matches.isNotEmpty() && foundMatch.compareAndSet(false, true)) {
                                matchedResult.set(apiResult)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            AppLogger.w(TAG, "Progressive attempt #$attemptNum (${checkpointSec}s) failed: ${e.message}")
                        }
                    }
                    activeJobs.add(job)
                }

                if (elapsedSec >= MAX_CAPTURE_SECONDS) {
                    break
                }
            }

            // 停止录音硬件后再等待仍在飞行中的识别请求结束（最多等它们自然返回）
            runCatching { audioRecord.stop() }

            if (!foundMatch.get()) {
                onProgress(
                    LiveCaptureProgress(
                        elapsedSec = (collectedSamples.toFloat() / sampleRate.toFloat()).coerceAtMost(15f),
                        maxDurationSec = 15f,
                        level = 0.08f,
                        waveformBars = List(WAVEFORM_BAR_COUNT) { 0.12f },
                        attemptCount = attemptCounter.get(),
                        statusText = "正在完成最终声纹比对..."
                    )
                )
                for (job in activeJobs) {
                    if (foundMatch.get()) break
                    job.join()
                }
            }

            // 若用户在中途（>= 1.5s）或结束时还没跑过最后一次有效切片，补做一次自适应识别
            val totalSec = collectedSamples.toDouble() / sampleRate.toDouble()
            if (!foundMatch.get() && isActive && totalSec >= 1.5 && attemptCounter.get() == 0) {
                val snapshot = pcmBuffer.copyOf(collectedSamples)
                val fpResult = NcmFingerprintEngine.fingerprintAdaptive(
                    pcm = snapshot,
                    sampleRate = sampleRate,
                    offsetSec = 0.0,
                    durationSec = totalSec
                )
                val finalResult = ncmApi.recognizeAudio(
                    rawData = fpResult.rawData,
                    durationSec = fpResult.formDurationSec,
                    sessionId = sessionId,
                    times = attemptCounter.incrementAndGet()
                )
                lastApiResult.set(finalResult)
                if (finalResult.matches.isNotEmpty()) {
                    matchedResult.set(finalResult)
                }
            }

            matchedResult.get()
                ?: lastApiResult.get()
                ?: AudioMatchApiResult(
                    matches = emptyList(),
                    httpStatus = 200,
                    apiCode = 200,
                    message = "未识别到匹配歌曲"
                )
        } finally {
            activeJobs.forEach { it.cancel() }
            runCatching {
                if (audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    audioRecord.stop()
                }
            }
            runCatching { audioRecord.release() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(
        source: AudioRecognitionSource,
        mediaProjection: MediaProjection?
    ): Pair<AudioRecord, Int>? {
        for (rate in SAMPLE_RATE_CANDIDATES) {
            val minBuf = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) continue
            val bufferSize = (minBuf * 3).coerceAtLeast(rate) // ~0.5s 缓冲防丢帧

            val record = try {
                when (source) {
                    AudioRecognitionSource.MICROPHONE -> {
                        AudioRecord(
                            MediaRecorder.AudioSource.MIC,
                            rate,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            bufferSize
                        )
                    }
                    AudioRecognitionSource.INTERNAL_PLAYBACK -> {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || mediaProjection == null) {
                            return null
                        }
                        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                            .build()
                        val audioFormat = AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()
                        AudioRecord.Builder()
                            .setAudioFormat(audioFormat)
                            .setBufferSizeInBytes(bufferSize)
                            .setAudioPlaybackCaptureConfig(captureConfig)
                            .build()
                    }
                    AudioRecognitionSource.MEDIA_FILE -> return null
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "createAudioRecord failed at rate=$rate source=$source: ${e.message}")
                null
            }

            if (record != null && record.state == AudioRecord.STATE_INITIALIZED) {
                return record to rate
            }
            record?.release()
        }
        return null
    }
}
