package Akari.NCM.player.data

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.api.ResolvedSongUrl
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.AudioFormat
import Akari.NCM.player.core.NcmArtistBrief
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.QualityLevel
import android.content.ContentValues
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    COMPLETED,
    FAILED
}

data class DownloadTaskState(
    val songId: String,
    val title: String,
    val artist: String,
    val targetQuality: QualityLevel,
    val status: DownloadStatus,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val errorMessage: String? = null
) {
    val progress: Float
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

@Serializable
data class DownloadedTrackRecord(
    val songId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val albumId: Long = 0L,
    val artistsList: List<NcmArtistBrief> = emptyList(),
    val coverUrl: String? = null,
    val durationMs: Long = 0L,
    val filePath: String,
    val uri: String,
    val format: String = AudioFormat.MP3.name,
    val requestedQuality: String = QualityLevel.EXHIGH.value,
    val actualQualityLevel: String? = null,
    val bitrateKbps: Int = 0,
    val sampleRateHz: Int = 0,
    val bitDepthBits: Int = 16,
    val channels: Int = 2,
    val mimeType: String? = null,
    val fileSizeBytes: Long = 0L,
    val hasEmbeddedNcmMetadata: Boolean = false,
    val downloadedAt: Long = System.currentTimeMillis()
) {
    fun toLocalPlayableMedia(): PlayableMedia.LocalNcm {
        val resolvedFormat = if (format.equals(AudioFormat.FLAC.name, ignoreCase = true) ||
            filePath.endsWith(".flac", ignoreCase = true)
        ) {
            AudioFormat.FLAC
        } else {
            AudioFormat.MP3
        }
        return PlayableMedia.LocalNcm(
            id = songId,
            title = title,
            artist = artist,
            album = album,
            coverUrl = coverUrl,
            durationMs = durationMs,
            uri = uri,
            format = resolvedFormat,
            isNcm = false,
            albumId = albumId,
            artistsList = artistsList,
            hasEmbeddedNcmMetadata = hasEmbeddedNcmMetadata
        )
    }
}

enum class AutoDownloadTriggerResult {
    STARTED,
    SKIPPED_DISABLED,
    SKIPPED_NOT_WIFI,
    SKIPPED_LOCAL_ONLY,
    SKIPPED_ALREADY_DOWNLOADED,
    SKIPPED_ALREADY_IN_PROGRESS
}

data class PlaylistDownloadTriggerResult(
    val enqueuedCount: Int = 0,
    val skippedDownloaded: Int = 0,
    val skippedInProgress: Int = 0,
    val skippedNotWifi: Boolean = false,
    val skippedDisabled: Boolean = false,
    val skippedMismatchCount: Int = 0,
    val skippedScanIssues: Boolean = false,
    val unmatchedLocalIssues: List<LocalScanFolderIssue> = emptyList()
)

data class DownloadQueueProgress(
    val completedCount: Int = 0,
    val totalCount: Int = 0,
    val activeCount: Int = 0,
    val failedCount: Int = 0,
    val remainingSeconds: Long? = null,
    val currentSongTitle: String? = null
) {
    val hasActiveTasks: Boolean
        get() = activeCount > 0

    val hasAnyTasks: Boolean
        get() = activeCount > 0 || failedCount > 0

    fun formatSummary(): String {
        val etaPart = remainingSeconds?.let { sec ->
            val clamped = sec.coerceAtLeast(0L)
            val mins = clamped / 60L
            val secs = clamped % 60L
            "  余剩 %02d ：%02d".format(mins, secs)
        } ?: "  余剩 -- ：--"
        return "$completedCount / ${totalCount}首$etaPart"
    }
}

class AudioDownloadManager(
    private val context: Context,
    private val ncmApi: NcmApi,
    private val sessionManager: UserSessionManager,
    private val playlistManager: PlaylistManager,
    private val downloadsDirOverride: File? = null,
    private val isWifiConnectedProvider: (() -> Boolean)? = null,
    private val songUrlResolver: (suspend (PlayableMedia.Online, QualityLevel) -> ResolvedSongUrl?)? = null,
    private val metadataEnricher: (suspend (PlayableMedia.Online) -> Pair<EmbeddedNcmMetadata, ByteArray?>)? = null,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val recordsFile = File(context.filesDir, RECORDS_FILE_NAME)
    private val recordsLock = Any()

    private val _activeTasks = MutableStateFlow<Map<String, DownloadTaskState>>(emptyMap())
    val activeTasks: StateFlow<Map<String, DownloadTaskState>> = _activeTasks.asStateFlow()

    private val _queueProgress = MutableStateFlow(DownloadQueueProgress())
    val queueProgress: StateFlow<DownloadQueueProgress> = _queueProgress.asStateFlow()

    private val _downloadedTracks = MutableStateFlow<List<DownloadedTrackRecord>>(emptyList())
    val downloadedTracks: StateFlow<List<DownloadedTrackRecord>> = _downloadedTracks.asStateFlow()

    private val downloadSemaphore = Semaphore(2)
    private val taskJobs = ConcurrentHashMap<String, Job>()
    private val taskInputs = ConcurrentHashMap<String, Pair<PlayableMedia.Online, QualityLevel>>()
    private val taskStartTimesMs = ConcurrentHashMap<String, Long>()
    private val batchLock = Any()
    private var batchCompletedCount: Int = 0
    private var batchTotalDurationMs: Long = 0L

    init {
        loadRecords()
    }

    fun getConfiguredDownloadPath(): String {
        return downloadsDirOverride?.absolutePath?.let { UserSessionManager.normalizeDownloadPath(it) }
            ?: sessionManager.getDownloadPath()
    }

    fun getDownloadsDirectory(): File {
        val dir = downloadsDirOverride ?: File(sessionManager.getDownloadPath())
        if (!dir.exists()) {
            runCatching { dir.mkdirs() }
        }
        return dir
    }

    fun isWifiConnected(): Boolean {
        isWifiConnectedProvider?.let { return it.invoke() }
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val activeNetwork = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        }.getOrDefault(false)
    }

    fun isDownloaded(songId: String): Boolean {
        val record = _downloadedTracks.value.firstOrNull { it.songId == songId } ?: return false
        return recordExists(record)
    }

    fun getDownloadedRecord(songId: String): DownloadedTrackRecord? {
        val record = _downloadedTracks.value.firstOrNull { it.songId == songId } ?: return null
        return record.takeIf { recordExists(it) }
    }

    fun getDownloadedQualityLevels(songId: String): Set<QualityLevel> {
        val record = getDownloadedRecord(songId) ?: return emptySet()
        val parsed = QualityLevel.fromValueOrNull(record.actualQualityLevel)
            ?: QualityLevel.fromValueOrNull(record.requestedQuality)
        return if (parsed != null) setOf(parsed) else emptySet()
    }

    fun isDownloading(songId: String): Boolean {
        val status = _activeTasks.value[songId]?.status
        return status == DownloadStatus.QUEUED || status == DownloadStatus.DOWNLOADING
    }

    /**
     * 启动异步音频下载任务（通常在用户手动选择目标音质后调用）。
     */
    fun enqueueDownload(
        song: PlayableMedia.Online,
        targetQuality: QualityLevel,
        isAutoDownload: Boolean = false,
        onComplete: ((Result<DownloadedTrackRecord>) -> Unit)? = null
    ): Boolean {
        if (isDownloading(song.id)) {
            return false
        }
        if (isAutoDownload && sessionManager.isAutoDownloadWifiOnlyEnabled() && !isWifiConnected()) {
            AppLogger.i(TAG, "Skip enqueue auto-download for '${song.title}': Wi-Fi only is enabled and device is not on Wi-Fi")
            return false
        }
        synchronized(batchLock) {
            val hasRunning = _activeTasks.value.values.any {
                it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
            }
            if (!hasRunning) {
                batchCompletedCount = 0
                batchTotalDurationMs = 0L
            }
        }
        taskInputs[song.id] = song to targetQuality
        updateTask(
            DownloadTaskState(
                songId = song.id,
                title = song.title,
                artist = song.artist,
                targetQuality = targetQuality,
                status = DownloadStatus.QUEUED
            )
        )
        syncDownloadedPlaylist(_downloadedTracks.value)
        val job = scope.launch {
            var elapsedMs = 1500L
            var skippedDueToWifiLoss = false
            val result = downloadSemaphore.withPermit {
                if (isAutoDownload && sessionManager.isAutoDownloadWifiOnlyEnabled() && !isWifiConnected()) {
                    skippedDueToWifiLoss = true
                    AppLogger.i(TAG, "Abort queued auto-download for '${song.title}': Wi-Fi disconnected before download start")
                    Result.failure(IOException("当前非 Wi-Fi，已跳过自动下载"))
                } else {
                    val startMs = System.currentTimeMillis()
                    taskStartTimesMs[song.id] = startMs
                    try {
                        downloadSongBlocking(song, targetQuality, isAutoDownload = isAutoDownload)
                    } finally {
                        elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1500L)
                        taskStartTimesMs.remove(song.id)
                    }
                }
            }
            if (skippedDueToWifiLoss) {
                taskInputs.remove(song.id)
                removeTask(song.id)
            } else if (result.isSuccess) {
                synchronized(batchLock) {
                    batchCompletedCount += 1
                    batchTotalDurationMs += elapsedMs
                }
            }
            taskJobs.remove(song.id)
            refreshQueueProgress()
            syncDownloadedPlaylist(_downloadedTracks.value)
            if (onComplete != null) {
                withContext(Dispatchers.Main) {
                    onComplete(result)
                }
            }
        }
        taskJobs[song.id] = job
        return true
    }

    /**
     * 下载网易云云盘原始上传文件到本地（优先走 `/eapi/cloud/dowonload` 原文件直链，失败回退常规音质链接）。
     */
    fun enqueueCloudOriginalDownload(
        song: PlayableMedia.Online,
        fallbackFileName: String? = null,
        onComplete: ((Result<DownloadedTrackRecord>) -> Unit)? = null
    ): Boolean {
        if (isDownloading(song.id)) return false
        val targetQuality = QualityLevel.LOSSLESS
        taskInputs[song.id] = song to targetQuality
        updateTask(
            DownloadTaskState(
                songId = song.id,
                title = song.title,
                artist = song.artist,
                targetQuality = targetQuality,
                status = DownloadStatus.QUEUED
            )
        )
        syncDownloadedPlaylist(_downloadedTracks.value)
        val job = scope.launch {
            val result = downloadSemaphore.withPermit {
                downloadCloudOriginalBlocking(song, fallbackFileName = fallbackFileName)
            }
            taskJobs.remove(song.id)
            refreshQueueProgress()
            syncDownloadedPlaylist(_downloadedTracks.value)
            if (onComplete != null) {
                withContext(Dispatchers.Main) {
                    onComplete(result)
                }
            }
        }
        taskJobs[song.id] = job
        return true
    }

    suspend fun downloadCloudOriginalBlocking(
        song: PlayableMedia.Online,
        fallbackFileName: String? = null
    ): Result<DownloadedTrackRecord> = withContext(Dispatchers.IO) {
        val targetQuality = QualityLevel.LOSSLESS
        updateTask(
            DownloadTaskState(
                songId = song.id,
                title = song.title,
                artist = song.artist,
                targetQuality = targetQuality,
                status = DownloadStatus.DOWNLOADING
            )
        )
        var tempFile: File? = null
        try {
            val original = Akari.NCM.player.api.NcmCloudDriveApi.getCloudOriginalFile(
                ncmApi = ncmApi,
                playSongId = song.id.toLongOrNull() ?: 0L,
                cloudFileId = song.cloudFileId
            ).getOrNull()

            val downloadUrl: String
            val expectedSize: Long
            val ext: String
            if (original != null) {
                downloadUrl = original.url
                expectedSize = original.fileSizeBytes
                ext = original.extension.ifBlank {
                    fallbackFileName?.substringAfterLast('.', "")?.lowercase().orEmpty().ifBlank { "mp3" }
                }
            } else {
                val resolved = ncmApi.getSongUrlDetails(song, targetQuality)
                    ?: throw IOException("未能获取云盘文件下载链接，请检查登录状态")
                downloadUrl = resolved.url
                expectedSize = resolved.size ?: 0L
                ext = resolveFileExtension(resolved, targetQuality)
            }

            val mimeType = mimeForExtension(ext)
            val fileName = buildSafeFileName(song, ext)
            val tmpDir = File(context.cacheDir, "download_tmp").apply { if (!exists()) mkdirs() }
            tempFile = File(tmpDir, "cloud_${song.id}_${System.currentTimeMillis()}.$ext.part")
            if (tempFile.exists()) tempFile.delete()

            val downloadedBytes = downloadUrlToFile(
                url = downloadUrl,
                destFile = tempFile,
                expectedSize = expectedSize
            ) { written, total ->
                updateTask(
                    DownloadTaskState(
                        songId = song.id,
                        title = song.title,
                        artist = song.artist,
                        targetQuality = targetQuality,
                        status = DownloadStatus.DOWNLOADING,
                        bytesDownloaded = written,
                        totalBytes = total
                    )
                )
            }
            if (downloadedBytes <= 0L || !tempFile.exists() || tempFile.length() <= 0L) {
                throw IOException("下载的云盘音频文件为空")
            }

            val finalSizeBytes = tempFile.length()
            val formatEnum = if (ext.equals("flac", ignoreCase = true)) AudioFormat.FLAC else AudioFormat.MP3
            val inspected = LocalAudioFileInspector.inspectFile(
                file = tempFile,
                isNcm = false,
                fallbackFormat = formatEnum,
                knownDurationMs = song.durationMs
            )

            val existingRecord = _downloadedTracks.value.firstOrNull { it.songId == song.id }
            if (existingRecord != null) {
                deleteRecordFile(existingRecord)
            }

            val savedTarget = persistTempFileToConfiguredPath(
                tempFile = tempFile,
                fileName = fileName,
                mimeType = mimeType
            )

            val record = DownloadedTrackRecord(
                songId = song.id,
                title = song.title,
                artist = song.artist,
                album = song.album,
                albumId = song.albumId,
                artistsList = song.artistsList,
                coverUrl = song.coverUrl,
                durationMs = song.durationMs,
                filePath = savedTarget.filePath,
                uri = savedTarget.uriString,
                format = formatEnum.name,
                requestedQuality = "cloud_original",
                actualQualityLevel = if (formatEnum == AudioFormat.FLAC) "lossless" else "exhigh",
                bitrateKbps = inspected?.bitrateKbps ?: 0,
                sampleRateHz = inspected?.sampleRateHz ?: 0,
                bitDepthBits = inspected?.bitDepthBits ?: 16,
                channels = inspected?.channels ?: 2,
                mimeType = inspected?.mimeType ?: mimeType,
                fileSizeBytes = finalSizeBytes,
                hasEmbeddedNcmMetadata = false,
                downloadedAt = System.currentTimeMillis()
            )

            upsertRecord(record)
            updateTask(
                DownloadTaskState(
                    songId = song.id,
                    title = song.title,
                    artist = song.artist,
                    targetQuality = targetQuality,
                    status = DownloadStatus.COMPLETED,
                    bytesDownloaded = finalSizeBytes,
                    totalBytes = finalSizeBytes
                )
            )
            Result.success(record)
        } catch (e: CancellationException) {
            removeTask(song.id)
            throw e
        } catch (e: Exception) {
            val message = e.message ?: "云盘文件下载失败"
            updateTask(
                DownloadTaskState(
                    songId = song.id,
                    title = song.title,
                    artist = song.artist,
                    targetQuality = targetQuality,
                    status = DownloadStatus.FAILED,
                    errorMessage = message
                )
            )
            Result.failure(e)
        } finally {
            runCatching { tempFile?.delete() }
        }
    }

    fun cancelTask(songId: String) {
        taskJobs.remove(songId)?.cancel()
        taskStartTimesMs.remove(songId)
        taskInputs.remove(songId)
        removeTask(songId)
        syncDownloadedPlaylist(_downloadedTracks.value)
    }

    fun cancelAllTasks() {
        val ids = taskJobs.keys.toList()
        ids.forEach { id -> taskJobs.remove(id)?.cancel() }
        taskStartTimesMs.clear()
        taskInputs.clear()
        _activeTasks.value = emptyMap()
        synchronized(batchLock) {
            batchCompletedCount = 0
            batchTotalDurationMs = 0L
        }
        refreshQueueProgress()
        syncDownloadedPlaylist(_downloadedTracks.value)
    }

    fun retryFailedTasks(): Int {
        val failedIds = _activeTasks.value.values
            .filter { it.status == DownloadStatus.FAILED }
            .map { it.songId }
        var retried = 0
        failedIds.forEach { songId ->
            val input = taskInputs[songId] ?: return@forEach
            removeTask(songId)
            if (enqueueDownload(input.first, input.second)) {
                retried += 1
            }
        }
        return retried
    }

    fun clearFailedTasks() {
        val failedIds = _activeTasks.value.values
            .filter { it.status == DownloadStatus.FAILED }
            .map { it.songId }
        failedIds.forEach { songId ->
            taskInputs.remove(songId)
            removeTask(songId)
        }
    }

    fun isAutoDownloadEnabledForPlaylist(playlist: CustomPlaylist): Boolean {
        if (playlist.isSystemLocalPlaylist) return false
        return if (playlistManager.isFavoriteCloudPlaylist(playlist)) {
            sessionManager.isAutoDownloadOnFavoriteEnabled()
        } else {
            playlist.autoDownloadEnabled
        }
    }

    /**
     * 歌单全量未下载歌曲自动下载 / 主动下载入口：
     * - forceManual = false：遵循对应歌单自动下载开关（收藏歌单走设置开关，其他歌单走各自开关）与仅 Wi-Fi 限制
     * - forceManual = true：用户点击歌单内独立“下载”按钮触发，不受自动下载开关与非 Wi-Fi 限制
     */
    fun autoDownloadPlaylist(
        playlist: CustomPlaylist,
        forceManual: Boolean = false,
        blockedSongIds: Set<String> = emptySet(),
        hasLocalScanIssues: Boolean = false
    ): PlaylistDownloadTriggerResult {
        if (playlist.isSystemLocalPlaylist) {
            return PlaylistDownloadTriggerResult(skippedDisabled = true)
        }
        if (!forceManual && !isAutoDownloadEnabledForPlaylist(playlist)) {
            return PlaylistDownloadTriggerResult(skippedDisabled = true)
        }
        if (!forceManual && hasLocalScanIssues) {
            AppLogger.w(
                TAG,
                "Skip autoDownloadPlaylist('${playlist.name}'): local folder scan reported match/read issues"
            )
            return PlaylistDownloadTriggerResult(skippedScanIssues = true)
        }
        if (!forceManual && sessionManager.isAutoDownloadWifiOnlyEnabled() && !isWifiConnected()) {
            return PlaylistDownloadTriggerResult(skippedNotWifi = true)
        }

        val downloadQuality = sessionManager.getEffectiveDownloadQualityLevel()
        val downloadedRecordById = _downloadedTracks.value.associateBy { it.songId }
        val unmatchedByFolder = linkedMapOf<String, LinkedHashSet<String>>()
        var enqueued = 0
        var skippedDownloaded = 0
        var skippedInProgress = 0
        var skippedMismatch = 0

        for (dto in playlist.songs) {
            val media = dto.toPlayableMedia()
            val online = when (media) {
                is PlayableMedia.Online -> media
                is PlayableMedia.LocalNcm -> {
                    val cloudId = dto.cloudSongId?.takeIf { it > 0L }?.toString()
                        ?: media.id.toLongOrNull()?.takeIf { it > 0L }?.toString()
                    val candidateOnline = cloudId?.let {
                        PlayableMedia.Online(
                            id = it,
                            title = media.title,
                            artist = media.artist,
                            album = media.album,
                            coverUrl = media.coverUrl,
                            durationMs = media.durationMs
                        )
                    }
                    if (candidateOnline != null && !isDownloaded(candidateOnline.id) &&
                        playlistManager.findLocalMatchRaw(candidateOnline) == null
                    ) {
                        if (!forceManual) {
                            // 先前已匹配为本地文件的歌曲本次未能匹配时，禁止主动重新下载，交由弹窗提示用户
                            skippedMismatch += 1
                            val (folderName, fileName) = LocalFolderManager.extractFolderAndFileName(
                                media.uri,
                                fallbackFileName = if (media.artist.isNotBlank() && !media.artist.equals("Unknown", ignoreCase = true)) {
                                    "${media.artist} - ${media.title}"
                                } else {
                                    media.title
                                }
                            )
                            unmatchedByFolder.getOrPut(folderName) { linkedSetOf() }.add(fileName)
                            continue
                        }
                        candidateOnline
                    } else {
                        skippedDownloaded += 1
                        continue
                    }
                }
            }

            if (isDownloaded(online.id) || playlistManager.findLocalMatchRaw(online) != null) {
                skippedDownloaded += 1
                continue
            }
            if (!forceManual && online.id in blockedSongIds) {
                skippedMismatch += 1
                continue
            }
            if (!forceManual) {
                val previousDownloadRecord = downloadedRecordById[online.id]
                if (previousDownloadRecord != null && !recordExists(previousDownloadRecord)) {
                    // 先前已下载过但当前目标路径文件匹配/读取失败时，禁止主动重新下载，交由弹窗提示用户
                    skippedMismatch += 1
                    val (folderName, fileName) = LocalFolderManager.extractFolderAndFileName(
                        previousDownloadRecord.filePath.ifBlank { previousDownloadRecord.uri },
                        fallbackFileName = "${previousDownloadRecord.artist} - ${previousDownloadRecord.title}"
                    )
                    unmatchedByFolder.getOrPut(folderName) { linkedSetOf() }.add(fileName)
                    continue
                }
            }
            if (isDownloading(online.id)) {
                skippedInProgress += 1
                continue
            }
            if (enqueueDownload(online, downloadQuality, isAutoDownload = !forceManual)) {
                enqueued += 1
            }
        }

        val unmatchedIssues = unmatchedByFolder.entries.map { (folderName, files) ->
            LocalScanFolderIssue(
                folderUri = folderName,
                folderDisplayName = folderName,
                failedFileNames = files.toList()
            )
        }

        AppLogger.i(
            TAG,
            "autoDownloadPlaylist('${playlist.name}', forceManual=$forceManual): enqueued=$enqueued, skippedDownloaded=$skippedDownloaded, skippedInProgress=$skippedInProgress, skippedMismatch=$skippedMismatch"
        )
        return PlaylistDownloadTriggerResult(
            enqueuedCount = enqueued,
            skippedDownloaded = skippedDownloaded,
            skippedInProgress = skippedInProgress,
            skippedMismatchCount = skippedMismatch,
            unmatchedLocalIssues = unmatchedIssues
        )
    }

    fun triggerAutoDownloadForEligiblePlaylists(
        blockedSongIds: Set<String> = emptySet(),
        hasLocalScanIssues: Boolean = false
    ): Int {
        return triggerAutoDownloadForEligiblePlaylistsDetailed(
            blockedSongIds = blockedSongIds,
            hasLocalScanIssues = hasLocalScanIssues
        ).enqueuedCount
    }

    fun triggerAutoDownloadForEligiblePlaylistsDetailed(
        blockedSongIds: Set<String> = emptySet(),
        hasLocalScanIssues: Boolean = false
    ): PlaylistDownloadTriggerResult {
        var totalEnqueued = 0
        var totalSkippedDownloaded = 0
        var totalSkippedInProgress = 0
        var totalSkippedMismatch = 0
        var anySkippedNotWifi = false
        var anySkippedScanIssues = false
        val collectedIssues = mutableListOf<LocalScanFolderIssue>()
        playlistManager.playlists.value.forEach { playlist ->
            if (isAutoDownloadEnabledForPlaylist(playlist)) {
                val res = autoDownloadPlaylist(
                    playlist = playlist,
                    forceManual = false,
                    blockedSongIds = blockedSongIds,
                    hasLocalScanIssues = hasLocalScanIssues
                )
                totalEnqueued += res.enqueuedCount
                totalSkippedDownloaded += res.skippedDownloaded
                totalSkippedInProgress += res.skippedInProgress
                totalSkippedMismatch += res.skippedMismatchCount
                if (res.skippedNotWifi) anySkippedNotWifi = true
                if (res.skippedScanIssues) anySkippedScanIssues = true
                if (res.unmatchedLocalIssues.isNotEmpty()) {
                    collectedIssues.addAll(res.unmatchedLocalIssues)
                }
            }
        }
        return PlaylistDownloadTriggerResult(
            enqueuedCount = totalEnqueued,
            skippedDownloaded = totalSkippedDownloaded,
            skippedInProgress = totalSkippedInProgress,
            skippedNotWifi = anySkippedNotWifi,
            skippedMismatchCount = totalSkippedMismatch,
            skippedScanIssues = anySkippedScanIssues,
            unmatchedLocalIssues = LocalFolderManager.mergeFolderIssues(collectedIssues)
        )
    }

    /**
     * 收藏自动下载入口：
     * - 遵循“收藏自动下载”总开关（默认关闭），仅负责收藏歌单及红心收藏歌曲
     * - 遵循“仅在 Wi-Fi 下自动下载”开关（默认开启）
     * - 尊重单曲排除列表
     * - 使用独立的“默认下载音质”设置，不修改在线播放音质
     */
    fun maybeAutoDownloadOnFavorite(
        media: PlayableMedia,
        onComplete: ((Result<DownloadedTrackRecord>) -> Unit)? = null
    ): AutoDownloadTriggerResult {
        if (!sessionManager.isAutoDownloadOnFavoriteEnabled()) {
            return AutoDownloadTriggerResult.SKIPPED_DISABLED
        }
        val online = media as? PlayableMedia.Online ?: return AutoDownloadTriggerResult.SKIPPED_LOCAL_ONLY
        if (isDownloaded(online.id)) {
            return AutoDownloadTriggerResult.SKIPPED_ALREADY_DOWNLOADED
        }
        if (isDownloading(online.id)) {
            return AutoDownloadTriggerResult.SKIPPED_ALREADY_IN_PROGRESS
        }
        if (sessionManager.isAutoDownloadWifiOnlyEnabled() && !isWifiConnected()) {
            AppLogger.i(TAG, "Skip auto-download for '${online.title}': Wi-Fi only is enabled and device is not on Wi-Fi")
            return AutoDownloadTriggerResult.SKIPPED_NOT_WIFI
        }

        val downloadQuality = sessionManager.getEffectiveDownloadQualityLevel()
        AppLogger.i(TAG, "Auto-downloading favorited song '${online.title}' (id=${online.id}) with quality=${downloadQuality.value}")
        enqueueDownload(online, downloadQuality, isAutoDownload = true, onComplete = onComplete)
        return AutoDownloadTriggerResult.STARTED
    }

    /**
     * 挂起执行音频下载（便于协程调用与单元测试直接验证完整落盘结果）。
     */
    suspend fun downloadSongBlocking(
        song: PlayableMedia.Online,
        targetQuality: QualityLevel,
        isAutoDownload: Boolean = false
    ): Result<DownloadedTrackRecord> = withContext(Dispatchers.IO) {
        if (isAutoDownload && sessionManager.isAutoDownloadWifiOnlyEnabled() && !isWifiConnected()) {
            removeTask(song.id)
            return@withContext Result.failure(IOException("当前非 Wi-Fi，已暂停自动下载"))
        }
        updateTask(
            DownloadTaskState(
                songId = song.id,
                title = song.title,
                artist = song.artist,
                targetQuality = targetQuality,
                status = DownloadStatus.DOWNLOADING
            )
        )

        var tempFile: File? = null
        try {
            val resolved = (songUrlResolver?.invoke(song, targetQuality)
                ?: ncmApi.getSongUrlDetails(song, targetQuality))
                ?: throw IOException("未能获取歌曲下载链接，请检查网络或登录状态")

            if (resolved.isFreeTrial) {
                throw IOException("该歌曲当前仅返回试听片段，无法下载完整音频")
            }

            val ext = resolveFileExtension(resolved, targetQuality)
            val mimeType = mimeForExtension(ext)
            val fileName = buildSafeFileName(song, ext)

            // 1. 先流式下载到应用私有临时文件，确保断点/失败不污染目标目录，同时便于完整读取文件头
            val tmpDir = File(context.cacheDir, "download_tmp").apply { if (!exists()) mkdirs() }
            tempFile = File(tmpDir, "${song.id}_${System.currentTimeMillis()}.$ext.part")
            if (tempFile.exists()) {
                tempFile.delete()
            }

            val downloadedBytes = downloadUrlToFile(
                url = resolved.url,
                destFile = tempFile,
                expectedSize = resolved.size ?: 0L
            ) { written, total ->
                updateTask(
                    DownloadTaskState(
                        songId = song.id,
                        title = song.title,
                        artist = song.artist,
                        targetQuality = targetQuality,
                        status = DownloadStatus.DOWNLOADING,
                        bytesDownloaded = written,
                        totalBytes = total
                    )
                )
            }

            if (downloadedBytes <= 0L || !tempFile.exists() || tempFile.length() <= 0L) {
                throw IOException("下载的音频文件为空")
            }

            // 1.5 为下载的音频文件嵌入网易云歌曲 UID、歌词、歌手与 UID、专辑与 UID 及封面
            val (embeddedMeta, coverBytes) = runCatching {
                metadataEnricher?.invoke(song)
                    ?: AudioMetadataEmbedder.fetchCompleteMetadataForSong(
                        song = song,
                        ncmApi = ncmApi,
                        httpClient = httpClient,
                        allowNetworkFetch = (songUrlResolver == null) && sessionManager.getApiBaseUrl().isNotBlank()
                    )
            }.getOrElse {
                AudioMetadataEmbedder.fetchCompleteMetadataForSong(
                    song = song,
                    ncmApi = null,
                    httpClient = httpClient,
                    allowNetworkFetch = false
                )
            }
            val embeddedOk = runCatching {
                AudioMetadataEmbedder.embedMetadataIntoFile(
                    file = tempFile,
                    extension = ext,
                    metadata = embeddedMeta,
                    coverBytes = coverBytes
                )
            }.getOrDefault(false)

            val finalSizeBytes = tempFile.length()
            val formatEnum = if (ext.equals("flac", ignoreCase = true)) AudioFormat.FLAC else AudioFormat.MP3
            val inspected = LocalAudioFileInspector.inspectFile(
                file = tempFile,
                isNcm = false,
                fallbackFormat = formatEnum,
                knownDurationMs = embeddedMeta.durationMs.takeIf { it > 0L } ?: song.durationMs
            )

            // 2. 删除同一 songId 的历史下载文件（若用户重新下载了不同音质）
            val existingRecord = _downloadedTracks.value.firstOrNull { it.songId == song.id }
            if (existingRecord != null) {
                deleteRecordFile(existingRecord)
            }

            // 3. 写入目标路径（支持默认网易云路径 /storage/emulated/0/Download/netease/cloudmusic/Music/、自定义路径与 SAF 目录）
            val savedTarget = persistTempFileToConfiguredPath(
                tempFile = tempFile,
                fileName = fileName,
                mimeType = mimeType
            )

            val record = DownloadedTrackRecord(
                songId = song.id,
                title = embeddedMeta.title.ifBlank { song.title },
                artist = embeddedMeta.artistDisplay.ifBlank { song.artist },
                album = embeddedMeta.album.ifBlank { song.album },
                albumId = embeddedMeta.albumId.takeIf { it > 0L } ?: song.albumId,
                artistsList = embeddedMeta.artists.ifEmpty { song.artistsList },
                coverUrl = embeddedMeta.coverUrl?.takeIf { it.isNotBlank() } ?: song.coverUrl,
                durationMs = embeddedMeta.durationMs.takeIf { it > 0L } ?: song.durationMs,
                filePath = savedTarget.filePath,
                uri = savedTarget.uriString,
                format = formatEnum.name,
                requestedQuality = targetQuality.value,
                actualQualityLevel = resolved.level ?: targetQuality.value,
                bitrateKbps = inspected?.bitrateKbps?.takeIf { it > 0 } ?: (resolved.bitrate ?: 0),
                sampleRateHz = inspected?.sampleRateHz?.takeIf { it > 0 } ?: (resolved.sampleRate ?: 0),
                bitDepthBits = inspected?.bitDepthBits?.takeIf { it > 0 } ?: 16,
                channels = inspected?.channels?.takeIf { it > 0 } ?: 2,
                mimeType = inspected?.mimeType ?: mimeType,
                fileSizeBytes = finalSizeBytes,
                hasEmbeddedNcmMetadata = embeddedOk,
                downloadedAt = System.currentTimeMillis()
            )

            upsertRecord(record)
            updateTask(
                DownloadTaskState(
                    songId = song.id,
                    title = song.title,
                    artist = song.artist,
                    targetQuality = targetQuality,
                    status = DownloadStatus.COMPLETED,
                    bytesDownloaded = finalSizeBytes,
                    totalBytes = finalSizeBytes
                )
            )
            AppLogger.i(TAG, "Downloaded '${song.title}' -> ${savedTarget.filePath} ($finalSizeBytes bytes, requested=${targetQuality.value}, actual=${record.actualQualityLevel})")
            Result.success(record)
        } catch (e: CancellationException) {
            removeTask(song.id)
            throw e
        } catch (e: Exception) {
            val message = e.message ?: "音频下载失败"
            AppLogger.e(TAG, "Download failed for '${song.title}' (id=${song.id}): $message", e)
            updateTask(
                DownloadTaskState(
                    songId = song.id,
                    title = song.title,
                    artist = song.artist,
                    targetQuality = targetQuality,
                    status = DownloadStatus.FAILED,
                    errorMessage = message
                )
            )
            Result.failure(e)
        } finally {
            runCatching { tempFile?.delete() }
        }
    }

    fun deleteDownloadedTrack(songId: String): Boolean {
        synchronized(recordsLock) {
            val target = _downloadedTracks.value.firstOrNull { it.songId == songId } ?: return false
            deleteRecordFile(target)
            val updated = _downloadedTracks.value.filterNot { it.songId == songId }
            saveRecordsLocked(updated)
            syncDownloadedPlaylist(updated)
            _downloadedTracks.value = updated
            removeTask(songId)
            return true
        }
    }

    fun totalDownloadedSizeBytes(): Long {
        return _downloadedTracks.value.sumOf { rec -> recordSizeBytes(rec) }
    }

    private data class SavedFileLocation(
        val filePath: String,
        val uriString: String
    )

    private fun persistTempFileToConfiguredPath(
        tempFile: File,
        fileName: String,
        mimeType: String
    ): SavedFileLocation {
        // 1. 显式目录覆盖（如单元测试）
        if (downloadsDirOverride != null) {
            return saveToFileSystemDir(tempFile, downloadsDirOverride, fileName)
        }

        val configuredPath = sessionManager.getDownloadPath()

        // 2. Android SAF 目录树 URI（用户通过系统文件夹选择器自定义路径）
        if (configuredPath.startsWith("content://", ignoreCase = true)) {
            return saveToSafTreeUri(tempFile, Uri.parse(configuredPath), fileName, mimeType)
        }

        // 3. Android 10+ 公共 Download/ 或 Music/ 目录（含默认路径 /storage/emulated/0/Download/netease/cloudmusic/Music/）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val mediaStoreTarget = resolveMediaStoreTarget(configuredPath)
            if (mediaStoreTarget != null) {
                val msSaved = runCatching {
                    saveToMediaStore(
                        tempFile = tempFile,
                        collectionUri = mediaStoreTarget.first,
                        relativePath = mediaStoreTarget.second,
                        configuredDirPath = configuredPath,
                        fileName = fileName,
                        mimeType = mimeType
                    )
                }.getOrNull()
                if (msSaved != null) {
                    return msSaved
                }
            }
        }

        // 4. 直接文件系统写入（Android 8-9、可写自定义路径或 MediaStore 不可用时的兜底）
        val targetDir = File(configuredPath)
        return try {
            saveToFileSystemDir(tempFile, targetDir, fileName)
        } catch (e: IOException) {
            throw IOException("无法写入下载目录「$configuredPath」(${e.message})，请在设置中通过「选择系统文件夹」授权自定义下载路径", e)
        }
    }

    private fun saveToFileSystemDir(
        tempFile: File,
        targetDir: File,
        fileName: String
    ): SavedFileLocation {
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw IOException("无法创建目录: ${targetDir.absolutePath}")
        }
        val targetFile = File(targetDir, fileName)
        if (targetFile.exists()) {
            targetFile.delete()
        }
        if (!tempFile.renameTo(targetFile)) {
            tempFile.inputStream().use { input ->
                FileOutputStream(targetFile).use { output ->
                    input.copyTo(output)
                }
            }
        }
        return SavedFileLocation(
            filePath = targetFile.absolutePath,
            uriString = Uri.fromFile(targetFile).toString()
        )
    }

    private fun saveToSafTreeUri(
        tempFile: File,
        treeUri: Uri,
        fileName: String,
        mimeType: String
    ): SavedFileLocation {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IOException("无法访问已选择的自定义下载文件夹，请重新授权")
        root.findFile(fileName)?.delete()
        val doc = root.createFile(mimeType, fileName)
            ?: throw IOException("无法在自定义文件夹中创建音频文件: $fileName")
        val out = context.contentResolver.openOutputStream(doc.uri, "w")
            ?: throw IOException("无法打开目标文件输出流")
        out.use { output ->
            tempFile.inputStream().use { input ->
                input.copyTo(output)
            }
            output.flush()
        }
        val displayDir = UserSessionManager.formatDownloadPathForDisplay(treeUri.toString())
        return SavedFileLocation(
            filePath = "$displayDir$fileName",
            uriString = doc.uri.toString()
        )
    }

    private fun saveToMediaStore(
        tempFile: File,
        collectionUri: Uri,
        relativePath: String,
        configuredDirPath: String,
        fileName: String,
        mimeType: String
    ): SavedFileLocation? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val cr = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val insertedUri = cr.insert(collectionUri, values) ?: return null
        try {
            val out = cr.openOutputStream(insertedUri, "w")
                ?: throw IOException("MediaStore 输出流为空")
            out.use { output ->
                tempFile.inputStream().use { input ->
                    input.copyTo(output)
                }
                output.flush()
            }
            val publishValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            cr.update(insertedUri, publishValues, null, null)
            val normalizedDir = UserSessionManager.normalizeDownloadPath(configuredDirPath)
            return SavedFileLocation(
                filePath = "$normalizedDir$fileName",
                uriString = insertedUri.toString()
            )
        } catch (e: Exception) {
            runCatching { cr.delete(insertedUri, null, null) }
            throw e
        }
    }

    private fun recordExists(record: DownloadedTrackRecord): Boolean {
        if (record.uri.startsWith("content://", ignoreCase = true)) {
            val contentUri = Uri.parse(record.uri)
            val fdExists = runCatching {
                context.contentResolver.openFileDescriptor(contentUri, "r")?.use { it.statSize > 0L }
            }.getOrNull()
            if (fdExists == true) return true
            val docExists = runCatching {
                DocumentFile.fromSingleUri(context, contentUri)?.exists() == true
            }.getOrDefault(false)
            if (docExists) return true
        }
        if (record.filePath.isNotBlank() && !record.filePath.startsWith("content://", ignoreCase = true)) {
            val f = File(record.filePath)
            if (f.exists() && f.length() > 0L) return true
        }
        return false
    }

    private fun recordSizeBytes(record: DownloadedTrackRecord): Long {
        if (record.filePath.isNotBlank() && !record.filePath.startsWith("content://", ignoreCase = true)) {
            val f = File(record.filePath)
            if (f.exists()) return f.length()
        }
        if (record.uri.startsWith("content://", ignoreCase = true)) {
            val statSize = runCatching {
                context.contentResolver.openFileDescriptor(Uri.parse(record.uri), "r")?.use { it.statSize }
            }.getOrNull()
            if (statSize != null && statSize > 0L) return statSize
        }
        return record.fileSizeBytes.coerceAtLeast(0L)
    }

    private fun deleteRecordFile(record: DownloadedTrackRecord) {
        if (record.uri.startsWith("content://", ignoreCase = true)) {
            val uri = Uri.parse(record.uri)
            runCatching {
                val docDeleted = DocumentFile.fromSingleUri(context, uri)?.delete() == true
                if (!docDeleted) {
                    context.contentResolver.delete(uri, null, null)
                }
            }
        }
        if (record.filePath.isNotBlank() && !record.filePath.startsWith("content://", ignoreCase = true)) {
            runCatching { File(record.filePath).delete() }
        }
    }

    private fun downloadUrlToFile(
        url: String,
        destFile: File,
        expectedSize: Long,
        onProgress: (Long, Long) -> Unit
    ): Long {
        if (url.startsWith("file://")) {
            val src = File(Uri.parse(url).path ?: throw IOException("无效的本地路径"))
            if (!src.exists()) throw IOException("源文件不存在")
            val total = src.length()
            src.inputStream().use { input ->
                FileOutputStream(destFile).use { output ->
                    return copyWithProgress(input, output, total, onProgress)
                }
            }
        }

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "AmePlayer/1.0")
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("下载服务器返回错误 (${response.code})")
            }
            val body = response.body ?: throw IOException("下载响应体为空")
            val contentLength = body.contentLength().takeIf { it > 0L } ?: expectedSize
            body.byteStream().use { input ->
                FileOutputStream(destFile).use { output ->
                    return copyWithProgress(input, output, contentLength, onProgress)
                }
            }
        }
    }

    private fun copyWithProgress(
        input: java.io.InputStream,
        output: OutputStream,
        totalBytes: Long,
        onProgress: (Long, Long) -> Unit
    ): Long {
        val buf = ByteArray(16 * 1024)
        var written = 0L
        var lastReported = 0L
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            output.write(buf, 0, read)
            written += read
            if (written - lastReported >= 64 * 1024L || (totalBytes > 0L && written >= totalBytes)) {
                lastReported = written
                onProgress(written, totalBytes)
            }
        }
        output.flush()
        onProgress(written, maxOf(totalBytes, written))
        return written
    }

    fun updateDownloadedTrackMetadata(targetUri: String, updatedMedia: PlayableMedia.LocalNcm): Boolean {
        synchronized(recordsLock) {
            var changed = false
            val updated = _downloadedTracks.value.map { rec ->
                if (rec.uri == targetUri) {
                    changed = true
                    rec.copy(
                        songId = updatedMedia.id.ifBlank { rec.songId },
                        title = updatedMedia.title.ifBlank { rec.title },
                        artist = updatedMedia.artist.ifBlank { rec.artist },
                        album = updatedMedia.album.ifBlank { rec.album },
                        albumId = updatedMedia.albumId.takeIf { it > 0L } ?: rec.albumId,
                        artistsList = updatedMedia.artistsList.ifEmpty { rec.artistsList },
                        coverUrl = updatedMedia.coverUrl?.takeIf { it.isNotBlank() } ?: rec.coverUrl,
                        durationMs = updatedMedia.durationMs.takeIf { it > 0L } ?: rec.durationMs,
                        hasEmbeddedNcmMetadata = updatedMedia.hasEmbeddedNcmMetadata || rec.hasEmbeddedNcmMetadata
                    )
                } else {
                    rec
                }
            }
            if (changed) {
                saveRecordsLocked(updated)
                syncDownloadedPlaylist(updated)
                _downloadedTracks.value = updated
            }
            return changed
        }
    }

    private fun upsertRecord(record: DownloadedTrackRecord) {
        synchronized(recordsLock) {
            val updated = listOf(record) + _downloadedTracks.value.filterNot { it.songId == record.songId }
            saveRecordsLocked(updated)
            syncDownloadedPlaylist(updated)
            _downloadedTracks.value = updated
        }
    }

    private fun loadRecords() {
        val recordsNeedingProbe: List<DownloadedTrackRecord>
        synchronized(recordsLock) {
            if (!recordsFile.exists()) {
                _downloadedTracks.value = emptyList()
                return
            }
            val loaded = runCatching {
                json.decodeFromString<List<DownloadedTrackRecord>>(recordsFile.readText())
            }.getOrDefault(emptyList())
            val existingPlaylistSongsByUri = playlistManager.playlists.value
                .firstOrNull { it.ncmPlaylistId == PlaylistManager.DOWNLOADED_PLAYLIST_ID }
                ?.songs
                ?.associateBy { it.uri }
                .orEmpty()
            var upgradedAny = false
            val existing = loaded.filter { recordExists(it) }.map { rec ->
                val savedDto = existingPlaylistSongsByUri[rec.uri]
                if (!rec.hasEmbeddedNcmMetadata && savedDto?.hasEmbeddedNcmMetadata == true) {
                    upgradedAny = true
                    rec.copy(
                        songId = savedDto.id.ifBlank { rec.songId },
                        title = savedDto.title.ifBlank { rec.title },
                        artist = savedDto.artist.ifBlank { rec.artist },
                        album = savedDto.album.ifBlank { rec.album },
                        albumId = savedDto.albumId.takeIf { it > 0L } ?: rec.albumId,
                        artistsList = savedDto.artistsList.ifEmpty { rec.artistsList },
                        coverUrl = savedDto.coverUrl?.takeIf { it.isNotBlank() } ?: rec.coverUrl,
                        durationMs = savedDto.durationMs.takeIf { it > 0L } ?: rec.durationMs,
                        hasEmbeddedNcmMetadata = true
                    )
                } else {
                    rec
                }
            }
            _downloadedTracks.value = existing
            if (existing.size != loaded.size || upgradedAny) {
                saveRecordsLocked(existing)
            }
            if (existing.isNotEmpty()) {
                syncDownloadedPlaylist(existing)
            }
            recordsNeedingProbe = existing.filter { !it.hasEmbeddedNcmMetadata }
        }
        // 后台轻量探测旧版已下载文件是否已在磁盘上嵌入了网易云元数据，避免重启后丢失标记
        if (recordsNeedingProbe.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                for (rec in recordsNeedingProbe) {
                    val embedded = AudioMetadataEmbedder.readEmbeddedNcmMetadata(
                        context.contentResolver,
                        Uri.parse(rec.uri)
                    )
                    if (embedded != null && embedded.songId > 0L) {
                        val upgradedMedia = rec.toLocalPlayableMedia().copy(
                            id = embedded.songId.toString(),
                            title = embedded.title.ifBlank { rec.title },
                            artist = embedded.artistDisplay.ifBlank { rec.artist },
                            album = embedded.album.ifBlank { rec.album },
                            albumId = embedded.albumId.takeIf { it > 0L } ?: rec.albumId,
                            artistsList = embedded.artists.ifEmpty { rec.artistsList },
                            coverUrl = embedded.coverUrl?.takeIf { it.isNotBlank() } ?: rec.coverUrl,
                            durationMs = embedded.durationMs.takeIf { it > 0L } ?: rec.durationMs,
                            hasEmbeddedNcmMetadata = true
                        )
                        updateDownloadedTrackMetadata(rec.uri, upgradedMedia)
                    }
                }
            }
        }
    }

    private fun saveRecordsLocked(records: List<DownloadedTrackRecord>) {
        runCatching {
            recordsFile.writeText(json.encodeToString(records))
        }.onFailure { e ->
            AppLogger.e(TAG, "Failed to persist downloaded tracks index: ${e.message}", e)
        }
    }

    private fun syncDownloadedPlaylist(records: List<DownloadedTrackRecord>) {
        val existingPlaylist = playlistManager.playlists.value
            .firstOrNull { it.ncmPlaylistId == PlaylistManager.DOWNLOADED_PLAYLIST_ID }
        val hasActiveOrFailed = _activeTasks.value.values.any {
            it.status == DownloadStatus.QUEUED ||
                it.status == DownloadStatus.DOWNLOADING ||
                it.status == DownloadStatus.FAILED
        }
        if (records.isEmpty() && !hasActiveOrFailed) {
            if (existingPlaylist != null) {
                playlistManager.deletePlaylist(existingPlaylist.id)
            }
            return
        }
        playlistManager.saveOrUpdateSyncedPlaylist(
            ncmPlaylistId = PlaylistManager.DOWNLOADED_PLAYLIST_ID,
            name = DOWNLOADED_PLAYLIST_NAME,
            coverImgUrl = records.firstOrNull()?.coverUrl,
            songs = records.map { it.toLocalPlayableMedia() }
        )
    }

    private fun refreshQueueProgress() {
        val tasks = _activeTasks.value.values
        val downloading = tasks.filter { it.status == DownloadStatus.DOWNLOADING }
        val queued = tasks.filter { it.status == DownloadStatus.QUEUED }
        val failed = tasks.filter { it.status == DownloadStatus.FAILED }
        val activeCount = downloading.size + queued.size

        if (activeCount == 0 && failed.isEmpty()) {
            synchronized(batchLock) {
                batchCompletedCount = 0
                batchTotalDurationMs = 0L
            }
            _queueProgress.value = DownloadQueueProgress()
            return
        }

        val completedSnap: Int
        val avgSecPerTrack: Double
        synchronized(batchLock) {
            completedSnap = batchCompletedCount
            avgSecPerTrack = if (batchCompletedCount > 0) {
                (batchTotalDurationMs.toDouble() / batchCompletedCount / 1000.0).coerceIn(2.0, 60.0)
            } else {
                6.0
            }
        }

        val totalCount = (completedSnap + activeCount + failed.size).coerceAtLeast(activeCount)
        val nowMs = System.currentTimeMillis()
        val remainingSeconds: Long? = if (activeCount > 0) {
            var estSec = 0.0
            for (t in downloading) {
                val startMs = taskStartTimesMs[t.songId]
                val elapsedSec = if (startMs != null) ((nowMs - startMs) / 1000.0).coerceAtLeast(0.5) else 1.0
                if (t.totalBytes > 0L && t.bytesDownloaded > 0L) {
                    val speedBps = t.bytesDownloaded.toDouble() / elapsedSec
                    val remBytes = (t.totalBytes - t.bytesDownloaded).coerceAtLeast(0L)
                    estSec += (remBytes / speedBps).coerceIn(1.0, 180.0)
                } else {
                    estSec += avgSecPerTrack * (1.0 - t.progress).coerceIn(0.2, 1.0)
                }
            }
            estSec += queued.size * avgSecPerTrack
            kotlin.math.ceil(estSec).toLong().coerceAtLeast(1L)
        } else {
            null
        }

        _queueProgress.value = DownloadQueueProgress(
            completedCount = completedSnap,
            totalCount = totalCount,
            activeCount = activeCount,
            failedCount = failed.size,
            remainingSeconds = remainingSeconds,
            currentSongTitle = downloading.firstOrNull()?.title ?: queued.firstOrNull()?.title
        )
    }

    private fun updateTask(task: DownloadTaskState) {
        _activeTasks.value = _activeTasks.value + (task.songId to task)
        refreshQueueProgress()
    }

    private fun removeTask(songId: String) {
        _activeTasks.value = _activeTasks.value - songId
        refreshQueueProgress()
    }

    companion object {
        private const val TAG = "AME_DOWNLOAD"
        private const val RECORDS_FILE_NAME = "downloaded_tracks.json"
        const val DOWNLOADED_PLAYLIST_NAME = "已下载音乐"

        internal fun resolveMediaStoreTarget(rawPath: String): Pair<Uri, String>? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
            val normalized = UserSessionManager.normalizeDownloadPath(rawPath)
            if (normalized.startsWith("content://", ignoreCase = true)) return null

            val prefixes = listOf("/storage/emulated/0/", "/sdcard/")
            val relFromRoot = prefixes.firstOrNull { normalized.startsWith(it, ignoreCase = true) }
                ?.let { normalized.substring(it.length) }
                ?: return null

            val cleanRel = relFromRoot.trimStart('/')
            return when {
                cleanRel.equals("Download/", ignoreCase = true) ||
                    cleanRel.startsWith("Download/", ignoreCase = true) -> {
                    val sub = cleanRel.substringAfter('/', "").trim('/')
                    val relativePath = if (sub.isEmpty()) {
                        "${Environment.DIRECTORY_DOWNLOADS}/"
                    } else {
                        "${Environment.DIRECTORY_DOWNLOADS}/$sub/"
                    }
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI to relativePath
                }
                cleanRel.equals("Music/", ignoreCase = true) ||
                    cleanRel.startsWith("Music/", ignoreCase = true) -> {
                    val sub = cleanRel.substringAfter('/', "").trim('/')
                    val relativePath = if (sub.isEmpty()) {
                        "${Environment.DIRECTORY_MUSIC}/"
                    } else {
                        "${Environment.DIRECTORY_MUSIC}/$sub/"
                    }
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to relativePath
                }
                else -> null
            }
        }

        private fun defaultHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        }

        internal fun resolveFileExtension(resolved: ResolvedSongUrl, requestedQuality: QualityLevel): String {
            val fromType = resolved.formatType?.trim()?.lowercase()?.removePrefix(".")
            if (!fromType.isNullOrBlank() && fromType in KNOWN_EXTENSIONS) {
                return fromType
            }
            val pathExt = resolved.url
                .substringBefore('?')
                .substringBefore('#')
                .substringAfterLast('/', "")
                .substringAfterLast('.', "")
                .lowercase()
            if (pathExt in KNOWN_EXTENSIONS) {
                return pathExt
            }
            return when (requestedQuality) {
                QualityLevel.STANDARD, QualityLevel.EXHIGH, QualityLevel.VIVID -> "mp3"
                QualityLevel.DOLBY -> "m4a"
                else -> "flac"
            }
        }

        internal fun buildSafeFileName(song: PlayableMedia, extension: String): String {
            val cleanArtist = sanitizeSegment(song.artist)
            val cleanTitle = sanitizeSegment(song.title).ifBlank { "track_${song.id}" }
            val cleanId = sanitizeSegment(song.id)
            val base = if (cleanArtist.isNotBlank()) {
                "$cleanArtist - $cleanTitle"
            } else {
                cleanTitle
            }
            val truncatedBase = if (base.length > 96) base.substring(0, 96).trim() else base
            val suffix = if (cleanId.isNotBlank()) " [$cleanId]" else ""
            return "$truncatedBase$suffix.$extension"
        }

        private fun sanitizeSegment(raw: String): String {
            return raw.replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .trim('.')
        }

        private fun mimeForExtension(ext: String): String {
            return when (ext.lowercase()) {
                "flac" -> "audio/flac"
                "mp3" -> "audio/mpeg"
                "m4a", "mp4", "aac" -> "audio/mp4a-latm"
                "wav" -> "audio/wav"
                "ogg" -> "audio/ogg"
                "opus" -> "audio/opus"
                "ec3", "eac3" -> "audio/eac3"
                "ac3" -> "audio/ac3"
                "ac4" -> "audio/ac4"
                else -> "audio/mpeg"
            }
        }

        private val KNOWN_EXTENSIONS = setOf("flac", "mp3", "m4a", "mp4", "aac", "wav", "ogg", "opus", "ec3", "eac3", "ac3", "ac4")
    }
}
