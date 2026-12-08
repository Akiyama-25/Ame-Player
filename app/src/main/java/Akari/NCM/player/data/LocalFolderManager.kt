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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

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

    suspend fun scanAllFolders() = withContext(Dispatchers.IO) {
        val dirs = getDirectories()
        if (dirs.isEmpty()) return@withContext
        val allMedia = mutableListOf<PlayableMedia>()
        val cr = context.contentResolver
        val scanSemaphore = Semaphore(4)

        for (dirUriStr in dirs) {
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
                val scanned = coroutineScope {
                    audioEntries.map { (uri, name) ->
                        async(Dispatchers.IO) {
                            scanSemaphore.withPermit {
                                NcmFileScanner.scanUri(uri, name, cr)
                            }
                        }
                    }.awaitAll().filterNotNull()
                }
                allMedia.addAll(scanned)
            } catch (e: Exception) {
                AppLogger.e("LocalFolder", "Error scanning $dirUriStr", e)
            }
        }

        playlistManager.saveOrUpdateSyncedPlaylist(
            ncmPlaylistId = -9999L,
            name = "本地扫描文件夹",
            coverImgUrl = null,
            songs = allMedia
        )
    }
}
