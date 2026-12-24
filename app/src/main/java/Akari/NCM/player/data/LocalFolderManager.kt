package Akari.NCM.player.data

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.PlayableMedia
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton

data class LocalScanFolderIssue(
    val folderUri: String,
    val folderDisplayName: String,
    val failedFileNames: List<String>
)

data class LocalScanReport(
    val totalScanned: Int = 0,
    val folderIssues: List<LocalScanFolderIssue> = emptyList(),
    val preservedFailedSongIds: Set<String> = emptySet()
) {
    val hasIssues: Boolean get() = folderIssues.isNotEmpty()
    val totalFailedFiles: Int get() = folderIssues.sumOf { it.failedFileNames.size }
}

@Singleton
class LocalFolderManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionManager: UserSessionManager,
    private val playlistManager: PlaylistManager,
    private val ncmApi: NcmApi
) {
    private val prefs = context.getSharedPreferences("local_folders", Context.MODE_PRIVATE)

    fun addDirectory(uri: String) {
        val current = getDirectories().toMutableSet()
        current.add(uri)
        prefs.edit().putStringSet("folders", current).apply()
    }

    fun removeDirectory(uri: String) {
        val current = getDirectories().toMutableSet()
        current.remove(uri)
        prefs.edit().putStringSet("folders", current).apply()
    }

    fun getDirectories(): Set<String> {
        return prefs.getStringSet("folders", emptySet()) ?: emptySet()
    }

    private fun isSupportedAudioFile(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".mp3") ||
            lower.endsWith(".flac") ||
            lower.endsWith(".ncm") ||
            lower.endsWith(".wav") ||
            lower.endsWith(".m4a")
    }

    /**
     * 优先使用 DocumentsContract 单次游标查询遍历 SAF 目录树，避免 DocumentFile.listFiles() 逐文件 IPC 开销；
     * 若目标 Provider 不支持 Tree Document ID 查询则安全回退到 DocumentFile 遍历。
     */
    private fun collectAudioEntriesFast(
        cr: ContentResolver,
        treeUri: Uri
    ): List<Pair<Uri, String>> {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        if (rootDocId.isNullOrBlank()) {
            return collectAudioEntriesFallback(treeUri)
        }

        val results = mutableListOf<Pair<Uri, String>>()
        val dirQueue = ArrayDeque<String>()
        dirQueue.add(rootDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )

        var querySucceeded = false
        while (dirQueue.isNotEmpty()) {
            val currentDocId = dirQueue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, currentDocId)
            val cursor = runCatching {
                cr.query(childrenUri, projection, null, null, null)
            }.getOrNull() ?: continue

            querySucceeded = true
            cursor.use { c ->
                val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (c.moveToNext()) {
                    if (idIdx < 0 || nameIdx < 0) continue
                    val docId = c.getString(idIdx) ?: continue
                    val displayName = c.getString(nameIdx) ?: ""
                    val mime = if (mimeIdx >= 0) c.getString(mimeIdx) else null
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        dirQueue.add(docId)
                    } else if (isSupportedAudioFile(displayName)) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        results.add(docUri to displayName)
                    }
                }
            }
        }

        return if (querySucceeded) results else collectAudioEntriesFallback(treeUri)
    }

    private fun collectAudioEntriesFallback(treeUri: Uri): List<Pair<Uri, String>> {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return emptyList()
        val queue = ArrayDeque<DocumentFile>()
        queue.add(root)
        val audioFiles = mutableListOf<Pair<Uri, String>>()
        while (queue.isNotEmpty()) {
            val currentDir = queue.removeFirst()
            for (file in currentDir.listFiles()) {
                if (file.isDirectory) {
                    queue.add(file)
                } else if (file.isFile) {
                    val name = file.name ?: ""
                    if (isSupportedAudioFile(name)) {
                        audioFiles.add(file.uri to name)
                    }
                }
            }
        }
        return audioFiles
    }

    suspend fun scanAllFolders(): LocalScanReport = withContext(Dispatchers.IO) {
        val dirs = getDirectories()
        if (dirs.isEmpty()) return@withContext LocalScanReport()

        val previousLocalTracks = playlistManager.playlists.value
            .find { it.ncmPlaylistId == PlaylistManager.LOCAL_FOLDER_PLAYLIST_ID }
            ?.songs
            .orEmpty()
            .mapNotNull { it.toPlayableMedia() as? PlayableMedia.LocalNcm }
        val previousByUri = previousLocalTracks.associateBy { it.uri }

        val allMedia = mutableListOf<PlayableMedia>()
        val folderIssues = mutableListOf<LocalScanFolderIssue>()
        val preservedFailedSongIds = mutableSetOf<String>()
        val cr = context.contentResolver
        val scanSemaphore = Semaphore(4)

        for (dirUriStr in dirs) {
            val folderDisplayName = formatFolderDisplayName(dirUriStr)
            val previousInFolder = previousLocalTracks.filter { it.uri.startsWith(dirUriStr) }
            try {
                val treeUri = Uri.parse(dirUriStr)
                try {
                    cr.takePersistableUriPermission(
                        treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                } catch (_: Exception) {
                    try {
                        cr.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (e: Exception) {
                        AppLogger.w("LocalFolder", "takePersistableUriPermission failed for $dirUriStr")
                    }
                }

                val audioEntries = collectAudioEntriesFast(cr, treeUri)
                if (audioEntries.isEmpty() && previousInFolder.isNotEmpty()) {
                    AppLogger.w(
                        "LocalFolder",
                        "Folder '$folderDisplayName' returned 0 entries (previously ${previousInFolder.size}); preserving cached entries"
                    )
                    allMedia.addAll(previousInFolder)
                    val failedNames = previousInFolder.map { prev ->
                        if (NcmFileScanner.isValidNcmSongId(prev.id, prev.uri)) {
                            preservedFailedSongIds.add(prev.id)
                        }
                        extractFolderAndFileName(prev.uri, prev.title).second
                    }.distinct()
                    if (failedNames.isNotEmpty()) {
                        folderIssues.add(
                            LocalScanFolderIssue(
                                folderUri = dirUriStr,
                                folderDisplayName = folderDisplayName,
                                failedFileNames = failedNames
                            )
                        )
                    }
                    continue
                }

                val failedFileNames = Collections.synchronizedList(mutableListOf<String>())
                val folderPreservedIds = Collections.synchronizedSet(mutableSetOf<String>())

                val scanned = coroutineScope {
                    audioEntries.map { (uri, name) ->
                        async(Dispatchers.IO) {
                            scanSemaphore.withPermit {
                                var result = NcmFileScanner.scanUriWithStatus(uri, name, cr)
                                if (result.metadataReadFailed) {
                                    delay(50)
                                    result = NcmFileScanner.scanUriWithStatus(uri, name, cr)
                                }
                                if (result.metadataReadFailed) {
                                    failedFileNames.add(name)
                                    val prev = previousByUri[uri.toString()]
                                    if (prev != null && NcmFileScanner.isValidNcmSongId(prev.id, prev.uri)) {
                                        folderPreservedIds.add(prev.id)
                                        prev
                                    } else {
                                        result.media
                                    }
                                } else {
                                    result.media
                                }
                            }
                        }
                    }.awaitAll().filterNotNull()
                }
                allMedia.addAll(scanned)
                preservedFailedSongIds.addAll(folderPreservedIds)
                if (failedFileNames.isNotEmpty()) {
                    folderIssues.add(
                        LocalScanFolderIssue(
                            folderUri = dirUriStr,
                            folderDisplayName = folderDisplayName,
                            failedFileNames = failedFileNames.distinct()
                        )
                    )
                }
            } catch (e: Exception) {
                AppLogger.e("LocalFolder", "Error scanning $dirUriStr", e)
                if (previousInFolder.isNotEmpty()) {
                    allMedia.addAll(previousInFolder)
                    val failedNames = previousInFolder.map { prev ->
                        if (NcmFileScanner.isValidNcmSongId(prev.id, prev.uri)) {
                            preservedFailedSongIds.add(prev.id)
                        }
                        extractFolderAndFileName(prev.uri, prev.title).second
                    }.distinct()
                    if (failedNames.isNotEmpty()) {
                        folderIssues.add(
                            LocalScanFolderIssue(
                                folderUri = dirUriStr,
                                folderDisplayName = folderDisplayName,
                                failedFileNames = failedNames
                            )
                        )
                    }
                }
            }
        }

        playlistManager.saveOrUpdateSyncedPlaylist(
            ncmPlaylistId = PlaylistManager.LOCAL_FOLDER_PLAYLIST_ID,
            name = "本地扫描文件夹",
            coverImgUrl = null,
            songs = allMedia
        )

        LocalScanReport(
            totalScanned = allMedia.size,
            folderIssues = folderIssues,
            preservedFailedSongIds = preservedFailedSongIds
        )
    }

    companion object {
        fun formatFolderDisplayName(folderUriOrPath: String): String {
            val trimmed = folderUriOrPath.trim()
            if (trimmed.isEmpty()) return "未知文件夹"
            val decoded = runCatching { Uri.decode(trimmed) }.getOrDefault(trimmed)
            if (decoded.startsWith("content://")) {
                val treePart = decoded.substringAfter("/tree/", "")
                    .substringBefore("/document/")
                    .ifBlank { decoded.substringAfter("/document/", "") }
                if (treePart.isNotBlank()) {
                    val afterColon = treePart.substringAfter(':', treePart).trim('/')
                    if (afterColon.isNotBlank()) return afterColon
                    return treePart
                }
            }
            val cleaned = decoded
                .removePrefix("file://")
                .removePrefix("/storage/emulated/0/")
                .trim('/')
            return cleaned.ifBlank { trimmed }
        }

        fun extractFolderAndFileName(
            uriOrPath: String,
            fallbackFileName: String
        ): Pair<String, String> {
            val trimmed = uriOrPath.trim()
            if (trimmed.isEmpty()) {
                return "未知文件夹" to fallbackFileName.ifBlank { "未知文件" }
            }
            val decoded = runCatching { Uri.decode(trimmed) }.getOrDefault(trimmed)
            if (decoded.startsWith("content://")) {
                val docPart = decoded.substringAfter("/document/", "")
                val treePart = decoded.substringAfter("/tree/", "").substringBefore("/document/")
                val docRelative = docPart.substringAfter(':', docPart).trim('/')
                if (docRelative.contains('/')) {
                    val folder = docRelative.substringBeforeLast('/')
                    val file = docRelative.substringAfterLast('/')
                    return folder.ifBlank { formatFolderDisplayName(trimmed) } to file.ifBlank { fallbackFileName }
                }
                val folder = formatFolderDisplayName(treePart.ifBlank { trimmed })
                val file = docRelative.ifBlank { fallbackFileName }
                return folder to file
            }
            val filePath = decoded.removePrefix("file://")
            val fileObj = File(filePath)
            val parent = fileObj.parent?.let { formatFolderDisplayName(it) } ?: "未知文件夹"
            val name = fileObj.name.ifBlank { fallbackFileName }
            return parent to name
        }

        fun mergeFolderIssues(
            vararg issueLists: List<LocalScanFolderIssue>
        ): List<LocalScanFolderIssue> {
            val grouped = linkedMapOf<String, Pair<String, LinkedHashSet<String>>>()
            for (list in issueLists) {
                for (issue in list) {
                    val key = issue.folderDisplayName.ifBlank { formatFolderDisplayName(issue.folderUri) }
                    val existing = grouped.getOrPut(key) { issue.folderUri to linkedSetOf() }
                    existing.second.addAll(issue.failedFileNames.filter { it.isNotBlank() })
                }
            }
            return grouped.entries
                .filter { it.value.second.isNotEmpty() }
                .map { (displayName, pair) ->
                    LocalScanFolderIssue(
                        folderUri = pair.first,
                        folderDisplayName = displayName,
                        failedFileNames = pair.second.toList()
                    )
                }
        }
    }
}
