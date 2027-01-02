package Akari.NCM.player.data.cloud

import Akari.NCM.player.api.CloudUploadApiGateway
import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.api.NcmCloudDriveApi
import Akari.NCM.player.api.NeteaseEndpoints
import Akari.NCM.player.api.NosCloudTransport
import Akari.NCM.player.api.NosCloudUploadClient
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.cloud.CloudFormatters
import Akari.NCM.player.core.cloud.CloudUploadBatchResult
import Akari.NCM.player.core.cloud.CloudUploadStatus
import Akari.NCM.player.core.cloud.CloudUploadTaskState
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/**
 * Serial upload queue for NetEase Cloud Drive supporting instant-upload (MD5 deduplication),
 * streaming NCM decryption, isolated NOS byte streaming, stage-level retry, and real-time progress.
 */
class CloudUploadManager internal constructor(
    private val context: Context?,
    private val apiGateway: CloudUploadApiGateway,
    private val nosTransport: NosCloudTransport = NosCloudUploadClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher)
) {
    constructor(context: Context, ncmApi: NcmApi) : this(
        context = context.applicationContext,
        apiGateway = NcmCloudDriveApi.uploadGateway(ncmApi)
    )

    companion object {
        private const val TAG = "CloudUploadManager"
        private const val PROGRESS_STEP = 0.02f
    }

    private val lock = Any()
    private val sourceMap = HashMap<String, CloudUploadSource>()
    private val pendingIds = ArrayDeque<String>()
    private var workerJob: Job? = null
    private var currentTaskId: String? = null
    private var batchSucceeded = 0
    private var batchFailed = 0

    private val _tasks = MutableStateFlow<List<CloudUploadTaskState>>(emptyList())
    val tasks: StateFlow<List<CloudUploadTaskState>> = _tasks.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _publishedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val publishedEvents: SharedFlow<Unit> = _publishedEvents.asSharedFlow()

    private val _batchFinished = MutableSharedFlow<CloudUploadBatchResult>(extraBufferCapacity = 4)
    val batchFinished: SharedFlow<CloudUploadBatchResult> = _batchFinished.asSharedFlow()

    fun enqueueUris(uris: List<Uri>): Int {
        val ctx = context ?: return 0
        val sources = uris.map { AndroidUriCloudUploadSource(ctx, it) }
        return enqueueSources(sources)
    }

    fun enqueueLocalMedia(media: PlayableMedia.LocalNcm): Int {
        val ctx = context ?: return 0
        return enqueueSources(listOf(AndroidUriCloudUploadSource.fromLocalMedia(ctx, media)))
    }

    internal fun enqueueSources(sources: List<CloudUploadSource>): Int {
        if (sources.isEmpty()) return 0
        var addedCount = 0
        synchronized(lock) {
            val activeKeys = _tasks.value.filter { it.isActive }.map { it.sourceKey }.toHashSet()
            val newTasks = ArrayList<CloudUploadTaskState>()
            for (source in sources.distinctBy { it.key }) {
                if (source.key in activeKeys) continue
                val id = UUID.randomUUID().toString()
                sourceMap[id] = source
                newTasks.add(
                    CloudUploadTaskState(
                        id = id,
                        sourceKey = source.key,
                        displayName = source.displayName,
                        status = CloudUploadStatus.QUEUED,
                        isNcmDecrypted = source.isNcmCandidate
                    )
                )
                pendingIds.addLast(id)
                activeKeys.add(source.key)
            }
            if (newTasks.isNotEmpty()) {
                _tasks.update { it + newTasks }
                addedCount = newTasks.size
                ensureWorkerLocked()
            }
        }
        return addedCount
    }

    fun retryTask(taskId: String): Boolean {
        synchronized(lock) {
            val existing = _tasks.value.firstOrNull { it.id == taskId } ?: return false
            if (existing.status != CloudUploadStatus.FAILED || !sourceMap.containsKey(taskId)) return false
            updateTaskState(taskId) {
                it.copy(status = CloudUploadStatus.QUEUED, errorMessage = null, progress = 0f)
            }
            pendingIds.addLast(taskId)
            ensureWorkerLocked()
            return true
        }
    }

    fun cancelTask(taskId: String) {
        synchronized(lock) {
            pendingIds.remove(taskId)
            val isCurrent = currentTaskId == taskId
            if (isCurrent) {
                workerJob?.cancel()
                workerJob = null
                currentTaskId = null
            }
            sourceMap.remove(taskId)
            _tasks.update { list -> list.filterNot { it.id == taskId } }
            if (isCurrent && pendingIds.isNotEmpty()) {
                ensureWorkerLocked()
            } else if (pendingIds.isEmpty() && currentTaskId == null) {
                _isRunning.value = false
            }
        }
    }

    fun clearFinished() {
        synchronized(lock) {
            val finishedIds = _tasks.value
                .filter { !it.isActive }
                .map { it.id }
                .toSet()
            finishedIds.forEach { sourceMap.remove(it) }
            _tasks.update { list -> list.filter { it.isActive } }
        }
    }

    fun clearAll() {
        synchronized(lock) {
            workerJob?.cancel()
            workerJob = null
            currentTaskId = null
            pendingIds.clear()
            sourceMap.clear()
            batchSucceeded = 0
            batchFailed = 0
            _tasks.value = emptyList()
            _isRunning.value = false
        }
    }

    private fun ensureWorkerLocked() {
        if (workerJob?.isActive == true) return
        _isRunning.value = true
        workerJob = scope.launch {
            while (true) {
                val nextId = synchronized(lock) {
                    val popped = pendingIds.removeFirstOrNull()
                    if (popped == null) {
                        finishBatchLocked()
                        null
                    } else {
                        currentTaskId = popped
                        popped
                    }
                } ?: break

                val ok = runUploadPipeline(nextId)
                synchronized(lock) {
                    if (currentTaskId == nextId) {
                        currentTaskId = null
                    }
                    if (ok) batchSucceeded++ else batchFailed++
                }
            }
        }
    }

    private fun finishBatchLocked() {
        workerJob = null
        currentTaskId = null
        _isRunning.value = false
        val result = CloudUploadBatchResult(succeeded = batchSucceeded, failed = batchFailed)
        batchSucceeded = 0
        batchFailed = 0
        if (result.succeeded + result.failed > 0) {
            _batchFinished.tryEmit(result)
        }
    }

    private fun taskById(taskId: String): CloudUploadTaskState? =
        _tasks.value.firstOrNull { it.id == taskId }

    private fun updateTaskState(taskId: String, transform: (CloudUploadTaskState) -> CloudUploadTaskState) {
        _tasks.update { list ->
            list.map { item -> if (item.id == taskId) transform(item) else item }
        }
    }

    private suspend fun runUploadPipeline(taskId: String): Boolean {
        val source = synchronized(lock) { sourceMap[taskId] } ?: return false
        var task = taskById(taskId) ?: return false

        fun mutate(transform: (CloudUploadTaskState) -> CloudUploadTaskState) {
            updateTaskState(taskId, transform)
            task = taskById(taskId) ?: task
        }

        return try {
            // Stage 0: Stream-decrypt NCM (if needed), hash MD5, measure exact size & extract metadata
            if (task.md5.isNullOrBlank() || task.fileSizeBytes <= 0L || task.metadata == null) {
                mutate {
                    it.copy(
                        status = if (source.isNcmCandidate) CloudUploadStatus.DECRYPTING_NCM else CloudUploadStatus.CHECKING,
                        errorMessage = null
                    )
                }
                val prepared = withContext(ioDispatcher) { source.prepareStream() }
                mutate {
                    it.copy(
                        md5 = prepared.md5,
                        fileSizeBytes = prepared.contentLength,
                        metadata = prepared.metadata,
                        displayName = prepared.metadata.title.ifBlank { it.displayName },
                        isNcmDecrypted = prepared.metadata.isNcmDecrypted
                    )
                }
            }

            val md5 = requireNotNull(task.md5)
            val fileSize = task.fileSizeBytes
            val metadata = requireNotNull(task.metadata)
            if (fileSize <= 0L) throw IOException("音频文件为空或不可读")

            // Stage 1: Cloud MD5 deduplication check (instant-upload eligibility)
            if (task.checkedSongId.isNullOrBlank()) {
                mutate { it.copy(status = CloudUploadStatus.CHECKING) }
                val check = apiGateway.checkUpload(
                    md5 = md5,
                    fileSize = fileSize,
                    bitrateBps = metadata.bitrateBps
                )
                mutate {
                    it.copy(
                        checkedSongId = check.songId,
                        needUpload = check.needUpload,
                        instantUploaded = !check.needUpload
                    )
                }
            }

            val checkedSongId = requireNotNull(task.checkedSongId)
            val needUpload = task.needUpload ?: true

            // Stage 2: Always allocate a fresh NOS token (never cache across retries)
            mutate { it.copy(status = CloudUploadStatus.ALLOCATING_TOKEN, progress = 0f) }
            val cleanBaseName = CloudFormatters.sanitizeCloudUploadBaseName(
                metadata.uploadFileName,
                metadata.extension
            )
            val tokenRes = apiGateway.allocNosToken(
                ext = metadata.extension,
                filename = cleanBaseName,
                md5 = md5
            )
            val bucket = tokenRes.bucket.ifBlank { NeteaseEndpoints.NOS_CLOUD_AUDIO_BUCKET }

            // Stage 3: Stream audio bytes directly to NOS if server doesn't already have this MD5
            if (needUpload) {
                val hosts = nosTransport.fetchUploadHosts(bucket)
                val host = hosts.firstOrNull()
                    ?: throw IOException("无法获取网易云 NOS 上传节点地址")
                mutate { it.copy(status = CloudUploadStatus.UPLOADING, progress = 0f) }
                var lastReportedProgress = 0f
                nosTransport.uploadStream(
                    host = host,
                    bucket = bucket,
                    objectKey = tokenRes.objectKey,
                    token = tokenRes.token,
                    md5 = md5,
                    mimeType = metadata.mimeType,
                    contentLength = fileSize,
                    openStream = source::openUploadStream,
                    onProgress = { pct ->
                        if (pct >= 1f || pct - lastReportedProgress >= PROGRESS_STEP) {
                            lastReportedProgress = pct
                            mutate { it.copy(progress = pct) }
                        }
                    }
                )
            } else {
                AppLogger.i(TAG, "Cloud instant-upload hit (MD5 match), skipping NOS upload: ${metadata.uploadFileName}")
            }

            // Stage 4: Register cloud track metadata
            mutate { it.copy(status = CloudUploadStatus.REGISTERING, progress = 1f) }
            val registeredSongId = apiGateway.registerCloudInfo(
                md5 = md5,
                checkedSongId = checkedSongId,
                fileName = metadata.uploadFileName,
                songTitle = metadata.title,
                artist = metadata.artist,
                album = metadata.album,
                bitrateBps = metadata.bitrateBps,
                resourceId = tokenRes.resourceId
            )

            // Stage 5: Publish track into user's private cloud drive
            mutate { it.copy(status = CloudUploadStatus.PUBLISHING) }
            apiGateway.publishCloudSong(registeredSongId)

            mutate {
                it.copy(
                    status = CloudUploadStatus.SUCCESS,
                    progress = 1f,
                    errorMessage = null
                )
            }
            _publishedEvents.tryEmit(Unit)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "Cloud upload failed for '${task.displayName}': ${e.message}")
            mutate {
                it.copy(
                    status = CloudUploadStatus.FAILED,
                    errorMessage = e.message ?: "上传云盘失败"
                )
            }
            false
        }
    }
}
