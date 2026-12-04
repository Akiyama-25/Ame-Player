package Akari.NCM.player.data.recognition

import Akari.NCM.player.MainActivity
import Akari.NCM.player.R
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.recognition.AudioRecognitionSource
import Akari.NCM.player.core.recognition.RecognizedSongMatch
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * 听歌识曲实时动态通知（Android 16+ Live Updates）管理器。
 *
 * - 识别过程中：使用红色单色录音图标（`ic_recognition_record`）与声纹状图标（`ic_recognition_voiceprint`），
 *   配合 `EXTRA_REQUEST_PROMOTED_ONGOING` + `EXTRA_SHORT_CRITICAL_TEXT` 展示实时录音与识别状态；
 * - 识别完成后：将最优匹配歌曲封面作为缩略图（`setLargeIcon`）嵌入实时通知，展示歌曲名称与艺术家；
 * - 点击实时通知可通过 `EXTRA_OPEN_AUDIO_RECOGNITION` 直达听歌识曲页面查看结果。
 */
object AudioRecognitionLiveNotificationManager {

    private const val TAG = "AME_RECOG_LIVE_NOTIF"

    const val CHANNEL_ID = "ame_audio_recognition_live"
    const val NOTIFICATION_ID = 4107
    const val EXTRA_OPEN_AUDIO_RECOGNITION = "open_audio_recognition"

    const val EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText"
    const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

    /** 录音与识曲过程使用的红色单色着色值（不启用 setColorized，保留 Live Updates 提升资格） */
    const val RECOGNITION_RECORDING_RED = 0xFFE53935.toInt()
    const val RESULT_TIMEOUT_MS = 180_000L

    private const val PROGRESS_UPDATE_MIN_INTERVAL_MS = 450L
    private const val COVER_MAX_SIZE_PX = 256

    @Volatile
    private var lastUpdateElapsedMs: Long = 0L

    @Volatile
    private var lastPhaseKey: String = ""

    @Volatile
    var lastRecognizedMatches: List<RecognizedSongMatch> = emptyList()
        private set

    @Volatile
    var lastStatusSummary: String? = null
        private set

    @Volatile
    var lastSource: AudioRecognitionSource? = null
        private set

    fun recordResult(
        matches: List<RecognizedSongMatch>,
        statusSummary: String?,
        source: AudioRecognitionSource
    ) {
        lastRecognizedMatches = matches
        lastStatusSummary = statusSummary
        lastSource = source
    }

    fun clearCachedResult() {
        lastRecognizedMatches = emptyList()
        lastStatusSummary = null
        lastSource = null
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "听歌识曲实时通知",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "在实时通知/实况窗中展示听歌识曲录音、识别进度与匹配结果"
                    setSound(null, null)
                    enableVibration(false)
                    enableLights(false)
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    fun createOpenRecognitionPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_AUDIO_RECOGNITION, true)
        }
        return PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * 判断当前进度文案是否已进入声纹比对/识别阶段（区别于纯录音采集阶段）。
     */
    fun isMatchingPhase(statusText: String): Boolean {
        return statusText.contains("声纹") ||
            statusText.contains("匹配") ||
            statusText.contains("识别") ||
            statusText.contains("特征") ||
            statusText.contains("曲库")
    }

    /**
     * 构建识曲进行中的实时动态通知：
     * - 录音阶段使用红色单色录音图标，识别阶段切换为红色单色声纹状图标；
     * - 卡片缩略图同步嵌入红色声纹徽章图标。
     */
    fun buildRecognizingNotification(
        context: Context,
        source: AudioRecognitionSource,
        statusText: String,
        isMatching: Boolean = isMatchingPhase(statusText),
        elapsedSec: Float = 0f,
        maxDurationSec: Float = 0f
    ): Notification {
        ensureChannel(context)

        val smallIconRes = if (isMatching) {
            R.drawable.ic_recognition_voiceprint
        } else {
            R.drawable.ic_recognition_record
        }
        val chipText = if (isMatching) "正在识别" else "正在录音"
        val title = when {
            isMatching -> "听歌识曲 · 正在识别"
            source == AudioRecognitionSource.MICROPHONE -> "听歌识曲 · 正在录音"
            source == AudioRecognitionSource.INTERNAL_PLAYBACK -> "听歌识曲 · 设备内录"
            else -> "听歌识曲 · 分析音频"
        }
        val content = statusText.ifBlank {
            if (isMatching) "正在匹配网易云声纹曲库..." else "正在采集音频声纹..."
        }

        val liveUpdateExtras = Bundle().apply {
            putCharSequence(EXTRA_SHORT_CRITICAL_TEXT, chipText)
            putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
            putBoolean("android.styledByProgress", false)
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(smallIconRes)
            .setColor(RECOGNITION_RECORDING_RED)
            .setLargeIcon(createRedVoiceprintLargeIcon())
            .setContentTitle(title)
            .setContentText(content)
            .setSubText(chipText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(createOpenRecognitionPendingIntent(context))
            .addExtras(liveUpdateExtras)

        if (maxDurationSec > 0f && elapsedSec > 0f) {
            val pct = ((elapsedSec / maxDurationSec) * 100f).toInt().coerceIn(0, 100)
            builder.setProgress(100, pct, false)
        } else {
            builder.setProgress(100, 0, true)
        }

        return builder.build()
    }

    /**
     * 构建识曲完成后的实时动态通知：
     * 将最优匹配歌曲的封面作为缩略图（`setLargeIcon`）嵌入通知，并展示歌曲名称与艺术家。
     */
    fun buildMatchResultNotification(
        context: Context,
        topMatch: RecognizedSongMatch,
        totalMatchCount: Int = 1,
        coverBitmap: Bitmap? = null
    ): Notification {
        ensureChannel(context)

        val songTitle = topMatch.song.displayTitle.ifBlank { topMatch.song.title.ifBlank { "未知歌曲" } }
        val artistText = topMatch.song.artist.ifBlank { "未知艺术家" }
        val contentText = if (totalMatchCount > 1) {
            "$artistText · 共 $totalMatchCount 首匹配，点击查看"
        } else {
            artistText
        }
        val chipText = "识曲完成"

        val liveUpdateExtras = Bundle().apply {
            putCharSequence(EXTRA_SHORT_CRITICAL_TEXT, chipText)
            putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
            putBoolean("android.styledByProgress", false)
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_recognition_voiceprint)
            .setContentTitle(songTitle)
            .setContentText(contentText)
            .setSubText(chipText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setAutoCancel(true)
            .setTimeoutAfter(RESULT_TIMEOUT_MS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(createOpenRecognitionPendingIntent(context))
            .addExtras(liveUpdateExtras)

        if (coverBitmap != null) {
            builder.setLargeIcon(coverBitmap)
        }

        return builder.build()
    }

    fun showRecognizing(
        context: Context,
        source: AudioRecognitionSource,
        statusText: String,
        isMatching: Boolean = isMatchingPhase(statusText),
        elapsedSec: Float = 0f,
        maxDurationSec: Float = 0f,
        force: Boolean = false
    ) {
        if (!hasPostNotificationPermission(context)) return
        val now = SystemClock.elapsedRealtime()
        val phaseKey = "${source.name}|$isMatching"
        if (!force && phaseKey == lastPhaseKey && (now - lastUpdateElapsedMs) < PROGRESS_UPDATE_MIN_INTERVAL_MS) {
            return
        }
        lastPhaseKey = phaseKey
        lastUpdateElapsedMs = now

        val notification = buildRecognizingNotification(
            context = context,
            source = source,
            statusText = statusText,
            isMatching = isMatching,
            elapsedSec = elapsedSec,
            maxDurationSec = maxDurationSec
        )
        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }.onFailure { e ->
            AppLogger.w(TAG, "Failed to post recognizing live notification: ${e.message}")
        }
    }

    fun showMatchResult(
        context: Context,
        matches: List<RecognizedSongMatch>,
        statusSummary: String?,
        source: AudioRecognitionSource,
        coverBitmap: Bitmap? = null
    ) {
        val topMatch = matches.firstOrNull() ?: return
        recordResult(matches = matches, statusSummary = statusSummary, source = source)
        if (!hasPostNotificationPermission(context)) return

        lastPhaseKey = "RESULT|${topMatch.song.id}"
        lastUpdateElapsedMs = SystemClock.elapsedRealtime()

        val notification = buildMatchResultNotification(
            context = context,
            topMatch = topMatch,
            totalMatchCount = matches.size,
            coverBitmap = coverBitmap
        )
        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }.onFailure { e ->
            AppLogger.w(TAG, "Failed to post match result live notification: ${e.message}")
        }
    }

    fun cancel(context: Context) {
        lastPhaseKey = ""
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }
    }

    /**
     * 异步加载歌曲封面缩略图，限制最大边长防止通知 Binder 超限。
     */
    suspend fun loadCoverThumbnailBitmap(coverUrl: String?): Bitmap? = withContext(Dispatchers.IO) {
        val rawUrl = coverUrl?.trim()?.takeIf { it.isNotBlank() } ?: return@withContext null
        val targetUrl = if (rawUrl.contains("music.126.net", ignoreCase = true) && !rawUrl.contains("param=")) {
            val sep = if (rawUrl.contains("?")) "&" else "?"
            "${rawUrl}${sep}param=${COVER_MAX_SIZE_PX}y${COVER_MAX_SIZE_PX}"
        } else {
            rawUrl
        }
        runCatching {
            val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 4_000
                instanceFollowRedirects = true
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val bytes = conn.inputStream.use { it.readBytes() }
                if (bytes.isEmpty()) return@runCatching null
                val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
                if (decoded.width > COVER_MAX_SIZE_PX || decoded.height > COVER_MAX_SIZE_PX) {
                    val scale = COVER_MAX_SIZE_PX.toFloat() / maxOf(decoded.width, decoded.height).toFloat()
                    val scaledW = (decoded.width * scale).toInt().coerceAtLeast(1)
                    val scaledH = (decoded.height * scale).toInt().coerceAtLeast(1)
                    val scaled = Bitmap.createScaledBitmap(decoded, scaledW, scaledH, true)
                    if (scaled !== decoded) decoded.recycle()
                    scaled
                } else {
                    decoded
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    /**
     * 绘制红色底色的声纹状缩略图标，用于在实时通知卡片右侧直观标识“正在录音与识别”。
     */
    internal fun createRedVoiceprintLargeIcon(sizePx: Int = 128): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = RECOGNITION_RECORDING_RED
            style = Paint.Style.FILL
        }
        val radius = sizePx * 0.24f
        canvas.drawRoundRect(RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), radius, radius, bgPaint)

        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.FILL
        }
        val barHeights = floatArrayOf(0.24f, 0.48f, 0.68f, 0.48f, 0.24f)
        val barWidth = sizePx * 0.085f
        val barGap = sizePx * 0.07f
        val totalWidth = barHeights.size * barWidth + (barHeights.size - 1) * barGap
        val startX = (sizePx - totalWidth) / 2f
        val centerY = sizePx / 2f
        val barCorner = barWidth / 2f

        for (i in barHeights.indices) {
            val h = sizePx * barHeights[i]
            val left = startX + i * (barWidth + barGap)
            val top = centerY - h / 2f
            canvas.drawRoundRect(RectF(left, top, left + barWidth, top + h), barCorner, barCorner, barPaint)
        }
        return bmp
    }

    private fun hasPostNotificationPermission(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }
}
