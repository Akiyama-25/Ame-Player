package Akari.NCM.player.data

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.AudioFormat
import Akari.NCM.player.core.NcmArtistBrief
import Akari.NCM.player.core.NcmUserPlaylist
import Akari.NCM.player.core.PlayableMedia
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class PlayableMediaDTO(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val coverUrl: String? = null,
    val durationMs: Long = 0L,
    val uri: String? = null,
    val format: String = "MP3",
    val isNcm: Boolean = false,
    val isLocal: Boolean = true,
    val alias: String? = null,
    val transName: String? = null,
    val albumId: Long = 0L,
    val artistsList: List<NcmArtistBrief> = emptyList(),
    val hasEmbeddedNcmMetadata: Boolean = false,
    val cloudSongId: Long? = null
) {
    fun toPlayableMedia(): PlayableMedia {
        val resolvedId = cloudSongId?.takeIf { it > 0L }?.toString() ?: id
        val isRealLocalUri = uri != null && (uri.startsWith("content://") || uri.startsWith("file://"))
        return if (isLocal && isRealLocalUri) {
            PlayableMedia.LocalNcm(
                id = resolvedId,
                title = title,
                artist = artist,
                album = album,
                coverUrl = coverUrl,
                durationMs = durationMs,
                uri = uri!!,
                format = if (format.equals("FLAC", ignoreCase = true)) AudioFormat.FLAC else AudioFormat.MP3,
                isNcm = isNcm,
                albumId = albumId,
                artistsList = artistsList,
                hasEmbeddedNcmMetadata = hasEmbeddedNcmMetadata
            )
        } else {
            PlayableMedia.Online(
                id = resolvedId,
                title = title,
                artist = artist,
                album = album,
                coverUrl = coverUrl,
                durationMs = durationMs,
                alias = alias,
                transName = transName,
                albumId = albumId,
                artistsList = artistsList
            )
        }
    }

    companion object {
        fun fromPlayableMedia(media: PlayableMedia, resolvedCloudSongId: Long? = null): PlayableMediaDTO {
            val effectiveCloudId = resolvedCloudSongId?.takeIf { it > 0L }
            return when (media) {
                is PlayableMedia.LocalNcm -> PlayableMediaDTO(
                    id = effectiveCloudId?.toString() ?: media.id,
                    title = media.title,
                    artist = media.artist,
                    album = media.album,
                    coverUrl = media.coverUrl,
                    durationMs = media.durationMs,
                    uri = media.uri,
                    format = media.format.name,
                    isNcm = media.isNcm,
                    isLocal = true,
                    albumId = media.albumId,
                    artistsList = media.artistsList,
                    hasEmbeddedNcmMetadata = media.hasEmbeddedNcmMetadata,
                    cloudSongId = effectiveCloudId
                )
                is PlayableMedia.Online -> PlayableMediaDTO(
                    id = effectiveCloudId?.toString() ?: media.id,
                    title = media.title,
                    artist = media.artist,
                    album = media.album,
                    coverUrl = media.coverUrl,
                    durationMs = media.durationMs,
                    isLocal = false,
                    alias = media.alias,
                    transName = media.transName,
                    albumId = media.albumId,
                    artistsList = media.artistsList,
                    cloudSongId = effectiveCloudId ?: media.id.toLongOrNull()?.takeIf { it > 0L }
                )
            }
        }
    }
}

@Serializable
enum class PlaylistCategory(val displayLabel: String) {
    CREATED("创建"),
    SUBSCRIBED_PLAYLIST("歌单"),
    SUBSCRIBED_ALBUM("专辑"),
    AME("Ame")
}

enum class PlaylistSortMode(val label: String) {
    TITLE_ASC("按歌曲名 (A → Z)"),
    TITLE_DESC("按歌曲名 (Z → A)"),
    ARTIST_ASC("按歌手名 (A → Z)"),
    ALBUM_ASC("按专辑名 (A → Z)"),
    REVERSE("倒序排列")
}

@Serializable
data class CustomPlaylist(
    val id: String,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    val songs: List<PlayableMediaDTO> = emptyList(),
    val ncmPlaylistId: Long? = null,        // 正数表示网易云歌单 ID，负数表示系统本地虚拟歌单
    val coverImgUrl: String? = null,         // 云端歌单/专辑封面图
    val lastSyncedAt: Long = 0L,             // 上次同步时间戳
    val category: PlaylistCategory? = null,  // 歌单分类（null 时按历史数据自动推断）
    val ncmAlbumId: Long? = null,            // 若非空且 > 0，表示该条目为网易云收藏专辑
    val description: String = "",            // 歌单简介（最多 1000 字）
    val tags: List<String> = emptyList(),    // 歌单标签
    val isPrivate: Boolean = false,          // 是否为隐私歌单
    val autoDownloadEnabled: Boolean = false,// 非收藏歌单的独立自动下载开关
    val excludedAutoDownloadSongIds: Set<String> = emptySet() // 该歌单内单独关闭自动下载的歌曲 ID
) {
    val isCloudAlbum: Boolean
        get() = (ncmAlbumId != null && ncmAlbumId > 0L) || category == PlaylistCategory.SUBSCRIBED_ALBUM

    val isCloudPlaylist: Boolean
        get() = !isCloudAlbum && ncmPlaylistId != null && ncmPlaylistId > 0L

    val isSystemLocalPlaylist: Boolean
        get() = ncmPlaylistId == PlaylistManager.LOCAL_FOLDER_PLAYLIST_ID ||
            ncmPlaylistId == PlaylistManager.DOWNLOADED_PLAYLIST_ID

    val resolvedCategory: PlaylistCategory
        get() = category ?: when {
            isCloudAlbum -> PlaylistCategory.SUBSCRIBED_ALBUM
            isSystemLocalPlaylist -> PlaylistCategory.AME
            ncmPlaylistId != null && ncmPlaylistId > 0L -> PlaylistCategory.CREATED
            else -> PlaylistCategory.AME
        }
}

@Serializable
data class CloudFavoriteCacheData(
    val uid: Long = 0L,
    val likedSongIds: Set<String> = emptySet(),
    val subscribedPlaylistIds: Set<Long> = emptySet(),
    val favoriteCloudPlaylistId: Long? = null,
    val updatedAt: Long = 0L
)

class PlaylistManager(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false
    }

    private val playlistFile = File(context.filesDir, "custom_playlists.json")
    private val favoriteCacheFile = File(context.filesDir, "cloud_favorites_aes256.enc")
    private val favoriteKeyFile = File(context.filesDir, ".cloud_favorites_key256.bin")
    private val favoriteCacheLock = Any()
    private val playlistFileLock = Any()
    private val playlistWriteVersion = AtomicLong(0L)
    private val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _playlists = MutableStateFlow<List<CustomPlaylist>>(emptyList())
    val playlists: StateFlow<List<CustomPlaylist>> = _playlists.asStateFlow()

    private val _favoriteSongIds = MutableStateFlow<Set<String>>(emptySet())
    val favoriteSongIds: StateFlow<Set<String>> = _favoriteSongIds.asStateFlow()

    private val _subscribedPlaylistIds = MutableStateFlow<Set<Long>>(emptySet())
    val subscribedPlaylistIds: StateFlow<Set<Long>> = _subscribedPlaylistIds.asStateFlow()

    @Volatile
    private var favoriteCloudPlaylistId: Long? = null

    @Volatile
    private var favoriteCacheUid: Long = 0L

    
    private var ncmIdMatchCache: Map<String, PlayableMedia.LocalNcm> = emptyMap()
    private var nonNcmLayer1Cache: Map<String, PlayableMedia.LocalNcm> = emptyMap()
    private var nonNcmLayer2Cache: Map<String, PlayableMedia.LocalNcm> = emptyMap()
    private var nonNcmLayer3Cache: Map<String, PlayableMedia.LocalNcm> = emptyMap()
    private var nonNcmLayer4Cache: Map<String, PlayableMedia.LocalNcm> = emptyMap()
    private var allLayer1Cache: Map<String, PlayableMedia.LocalNcm> = emptyMap()
    private var allLayer2Cache: Map<String, PlayableMedia.LocalNcm> = emptyMap()
    private var allLayer3Cache: Map<String, PlayableMedia.LocalNcm> = emptyMap()
    private var allLayer4Cache: Map<String, PlayableMedia.LocalNcm> = emptyMap()

    private fun updateLocalMatchCache(list: List<CustomPlaylist>) {
        val localPlaylist = list.find { it.ncmPlaylistId == LOCAL_FOLDER_PLAYLIST_ID }
        val downloadedPlaylist = list.find { it.ncmPlaylistId == DOWNLOADED_PLAYLIST_ID }
        if (localPlaylist == null && downloadedPlaylist == null) {
            ncmIdMatchCache = emptyMap()
            nonNcmLayer1Cache = emptyMap()
            nonNcmLayer2Cache = emptyMap()
            nonNcmLayer3Cache = emptyMap()
            nonNcmLayer4Cache = emptyMap()
            allLayer1Cache = emptyMap()
            allLayer2Cache = emptyMap()
            allLayer3Cache = emptyMap()
            allLayer4Cache = emptyMap()
            return
        }

        val idMap = mutableMapOf<String, PlayableMedia.LocalNcm>()
        val nonNcmL1 = mutableMapOf<String, PlayableMedia.LocalNcm>()
        val nonNcmL2 = mutableMapOf<String, PlayableMedia.LocalNcm>()
        val nonNcmL3 = mutableMapOf<String, PlayableMedia.LocalNcm>()
        val nonNcmL4 = mutableMapOf<String, PlayableMedia.LocalNcm>()
        val allL1 = mutableMapOf<String, PlayableMedia.LocalNcm>()
        val allL2 = mutableMapOf<String, PlayableMedia.LocalNcm>()
        val allL3 = mutableMapOf<String, PlayableMedia.LocalNcm>()
        val allL4 = mutableMapOf<String, PlayableMedia.LocalNcm>()

        // 优先索引已下载歌曲（具备精确网易云歌曲 ID）
        for (dto in downloadedPlaylist?.songs.orEmpty()) {
            val media = dto.toPlayableMedia() as? PlayableMedia.LocalNcm ?: continue
            if (media.id.isNotBlank()) {
                idMap[media.id] = media
            }
        }

        for (dto in localPlaylist?.songs.orEmpty()) {
            val media = dto.toPlayableMedia() as? PlayableMedia.LocalNcm ?: continue

            // 优先记录具有 NCM ID 或已嵌入网易云元数据的本地曲目
            val hasValidEmbeddedUid = media.hasEmbeddedNcmMetadata && (media.id.toLongOrNull() ?: 0L) > 0L
            if (media.isNcm || hasValidEmbeddedUid) {
                idMap.putIfAbsent(media.id, media)
                val k1 = layer1Key(media.title, media.artist)
                val k2 = layer2Key(media.title, media.artist)
                val normTitle3 = normalizeTitleLayer3(media.title).lowercase()
                val normArtist3 = normalizeArtistLayer3(media.artist).lowercase()
                val k3 = "$normTitle3 - $normArtist3"
                val strippedArtist4 = normArtist3.replace(REGEX_LEADING_TRACK_NUM, "").trim().ifEmpty { normArtist3 }
                val k4 = "$normTitle3 - $strippedArtist4"
                allL1.putIfAbsent(k1, media)
                allL2.putIfAbsent(k2, media)
                allL3.putIfAbsent(k3, media)
                allL4.putIfAbsent(k4, media)
            } else {
                // 非 NCM 文件：title 为原始文件名（未区分艺术家与歌名）
                val rawName = media.title
                val candidatePairs = mutableListOf<Pair<String, String>>()

                if (media.artist.isNotBlank()) {
                    candidatePairs.add(rawName to media.artist)
                }

                val hyphenParts = rawName.split(" - ", limit = 2)
                if (hyphenParts.size == 2) {
                    val p0 = hyphenParts[0].trim()
                    val p1 = hyphenParts[1].trim()
                    candidatePairs.add(p1 to p0) // (title, artist)
                    candidatePairs.add(p0 to p1) // (artist, title)
                }
                candidatePairs.add(rawName to "")

                for ((t, a) in candidatePairs) {
                    val k1 = layer1Key(t, a)
                    val k2 = layer2Key(t, a)
                    val normTitle3 = normalizeTitleLayer3(t).lowercase()
                    val normArtist3 = normalizeArtistLayer3(a).lowercase()
                    val k3 = "$normTitle3 - $normArtist3"
                    val strippedArtist4 = normArtist3.replace(REGEX_LEADING_TRACK_NUM, "").trim().ifEmpty { normArtist3 }
                    val k4 = "$normTitle3 - $strippedArtist4"
                    nonNcmL1.putIfAbsent(k1, media)
                    nonNcmL2.putIfAbsent(k2, media)
                    nonNcmL3.putIfAbsent(k3, media)
                    nonNcmL4.putIfAbsent(k4, media)

                    allL1.putIfAbsent(k1, media)
                    allL2.putIfAbsent(k2, media)
                    allL3.putIfAbsent(k3, media)
                    allL4.putIfAbsent(k4, media)
                }
            }
        }

        ncmIdMatchCache = idMap
        nonNcmLayer1Cache = nonNcmL1
        nonNcmLayer2Cache = nonNcmL2
        nonNcmLayer3Cache = nonNcmL3
        nonNcmLayer4Cache = nonNcmL4
        allLayer1Cache = allL1
        allLayer2Cache = allL2
        allLayer3Cache = allL3
        allLayer4Cache = allL4
    }

    /**
     * 查找与云端歌曲匹配的本地音频条目原始扫描对象
     */
    fun findLocalMatchRaw(onlineMedia: PlayableMedia.Online): PlayableMedia.LocalNcm? {
        // 1. 优先使用 NCM 文件内或已嵌入的网易云歌曲 ID 进行精确匹配
        ncmIdMatchCache[onlineMedia.id]?.let { return it }

        val k1 = layer1Key(onlineMedia.title, onlineMedia.artist)
        val k2 = layer2Key(onlineMedia.title, onlineMedia.artist)
        val k3 = layer3Key(onlineMedia.title, onlineMedia.artist)
        val k4 = layer4Key(onlineMedia.title, onlineMedia.artist)

        // 2. 对非 NCM 文件使用歌曲名多重匹配
        // 第一层：按照原始格式匹配，不忽略任何特殊字符与空格
        nonNcmLayer1Cache[k1]?.let { return it }

        // 第二层：将制作人部分的分割符号“/”替换为空格后匹配
        nonNcmLayer2Cache[k2]?.let { return it }

        // 第三层：在第二层的基础上，额外将制作人部分的特殊符号（如“*”）替换为空格后匹配
        nonNcmLayer3Cache[k3]?.let { return it }

        // 第四层：兼容首部数字/序号被截断或带曲目编号的情况（如 "7_7" -> "_7"、"164 GUMI" -> "GUMI"）
        nonNcmLayer4Cache[k4]?.let { return it }

        // 3. 兜底：若非 NCM 文件未命中，允许对其他本地项同样按多重层级顺序匹配
        allLayer1Cache[k1]?.let { return it }
        allLayer2Cache[k2]?.let { return it }
        allLayer3Cache[k3]?.let { return it }
        allLayer4Cache[k4]?.let { return it }

        // 4. 纯曲名匹配兜底（当本地文件为纯曲名命名时）
        val kTitle1 = layer1Key(onlineMedia.title, "")
        val kTitle2 = layer2Key(onlineMedia.title, "")
        nonNcmLayer1Cache[kTitle1]?.let { return it }
        nonNcmLayer2Cache[kTitle2]?.let { return it }
        allLayer1Cache[kTitle1]?.let { return it }
        allLayer2Cache[kTitle2]?.let { return it }

        return null
    }

    /**
     * 查找与云端歌曲匹配的本地音频条目。
     *
     * 依据规则：非NCM文件直接显示原始文件名的设定仅应用于本地扫描歌单；
     * 在云端歌单或使用云端歌单的播放列表中匹配本地非NCM文件时，必须保留云端原本的歌曲ID、标题、艺术家、专辑与封面，
     * 仅替换音频源 URI 和解码格式以使用本地高质量文件播放。
     */
    fun findLocalMatch(onlineMedia: PlayableMedia.Online): PlayableMedia.LocalNcm? {
        val matched = findLocalMatchRaw(onlineMedia) ?: return null
        return matched.copy(
            id = onlineMedia.id,
            title = onlineMedia.title,
            artist = onlineMedia.artist,
            album = onlineMedia.album,
            coverUrl = onlineMedia.coverUrl ?: matched.coverUrl,
            durationMs = if (onlineMedia.durationMs > 0L) onlineMedia.durationMs else matched.durationMs,
            albumId = onlineMedia.albumId.takeIf { it > 0L } ?: matched.albumId,
            artistsList = onlineMedia.artistsList.ifEmpty { matched.artistsList }
        )
    }

    companion object {
        const val LOCAL_FOLDER_PLAYLIST_ID = -9999L
        const val DOWNLOADED_PLAYLIST_ID = -9998L

        private val REGEX_DOUBLE_QUOTES = Regex("[\u201C\u201D\u201E\u201F\u2033\uFF02]")
        private val REGEX_SINGLE_QUOTES = Regex("[\u2018\u2019\u201A\u201B\u2032\uFF07\u0060\u00B4]")
        private val REGEX_SLASHES = Regex("[\uFF0F\u2215\u2044]")
        private val REGEX_BACKSLASHES = Regex("[\uFF3C\u2216]")
        private val REGEX_COLONS = Regex("[\uFF1A\u2236\uA789]")
        private val REGEX_ASTERISKS = Regex("[\uFF0A\u2217\u204E]")
        private val REGEX_PIPES = Regex("[\uFF5C\u2223\u00A6]")
        private val REGEX_WHITESPACE = Regex("\\s+")
        private val REGEX_SPECIAL_CHARS = Regex("[*\"<>?\\\\|:]")
        private val REGEX_LEADING_TRACK_NUM = Regex("^\\d+\\.?\\s*")

        private fun unifyFullWidth(input: String): String {
            return java.text.Normalizer.normalize(input, java.text.Normalizer.Form.NFKC)
                .replace('\u301C', '~') // 兼容日文波浪号 〜 与全角/半角 ~
                .replace(REGEX_DOUBLE_QUOTES, "\"") // 兼容中文/弯双引号 “ ” 等转标准双引号
                .replace(REGEX_SINGLE_QUOTES, "'") // 兼容弯单引号 ‘ ’ 等转标准单引号
                .replace(REGEX_SLASHES, "/") // 兼容全角/特殊斜杠
                .replace(REGEX_BACKSLASHES, "\\") // 兼容全角/特殊反斜杠
                .replace(REGEX_COLONS, ":") // 兼容特殊冒号
                .replace(REGEX_ASTERISKS, "*") // 兼容特殊星号
                .replace(REGEX_PIPES, "|") // 兼容特殊竖线
        }

        fun normalizeArtistLayer2(artist: String): String {
            return artist.replace('/', ' ')
                .replace(REGEX_WHITESPACE, " ")
                .trim()
        }

        fun normalizeTitleLayer2(title: String): String {
            return title.replace('/', ' ')
                .replace(REGEX_WHITESPACE, " ")
                .trim()
        }

        fun normalizeArtistLayer3(artist: String): String {
            return unifyFullWidth(artist)
                .replace('/', ' ')
                .replace(REGEX_SPECIAL_CHARS, " ")
                .replace(REGEX_WHITESPACE, " ")
                .trim()
        }

        fun normalizeArtistLayer4(artist: String): String {
            val base = normalizeArtistLayer3(artist)
            val stripped = base.replace(REGEX_LEADING_TRACK_NUM, "").trim()
            return stripped.ifEmpty { base }
        }

        fun normalizeTitleLayer3(title: String): String {
            return unifyFullWidth(title)
                .replace('/', ' ')
                .replace(REGEX_SPECIAL_CHARS, " ")
                .replace(REGEX_WHITESPACE, " ")
                .trim()
        }

        fun layer1Key(title: String, artist: String): String {
            return "${title.trim().lowercase()} - ${artist.trim().lowercase()}"
        }

        fun layer2Key(title: String, artist: String): String {
            return "${normalizeTitleLayer2(title).lowercase()} - ${normalizeArtistLayer2(artist).lowercase()}"
        }

        fun layer3Key(title: String, artist: String): String {
            return "${normalizeTitleLayer3(title).lowercase()} - ${normalizeArtistLayer3(artist).lowercase()}"
        }

        fun layer4Key(title: String, artist: String): String {
            return "${normalizeTitleLayer3(title).lowercase()} - ${normalizeArtistLayer4(artist).lowercase()}"
        }
    }

init {
        loadPlaylists()
        loadEncryptedFavoritesCache()
    }

    private fun getOrCreateAes256Key(): SecretKeySpec {
        synchronized(favoriteCacheLock) {
            if (favoriteKeyFile.exists()) {
                val existing = runCatching { favoriteKeyFile.readBytes() }.getOrNull()
                if (existing != null && existing.size == 32) {
                    return SecretKeySpec(existing, "AES")
                }
            }
            val keyBytes = ByteArray(32)
            SecureRandom().nextBytes(keyBytes)
            runCatching { favoriteKeyFile.writeBytes(keyBytes) }
            return SecretKeySpec(keyBytes, "AES")
        }
    }

    private fun loadEncryptedFavoritesCache() {
        synchronized(favoriteCacheLock) {
            if (!favoriteCacheFile.exists()) {
                _favoriteSongIds.value = emptySet()
                _subscribedPlaylistIds.value = emptySet()
                favoriteCloudPlaylistId = null
                favoriteCacheUid = 0L
                return
            }
            try {
                val bytes = favoriteCacheFile.readBytes()
                val headerSize = 4 + 12 // "ACF2" + 12-byte GCM IV
                if (bytes.size <= headerSize ||
                    bytes[0] != 'A'.code.toByte() ||
                    bytes[1] != 'C'.code.toByte() ||
                    bytes[2] != 'F'.code.toByte() ||
                    bytes[3] != '2'.code.toByte()
                ) {
                    return
                }
                val iv = bytes.copyOfRange(4, 16)
                val cipherText = bytes.copyOfRange(16, bytes.size)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, getOrCreateAes256Key(), GCMParameterSpec(128, iv))
                val plainBytes = cipher.doFinal(cipherText)
                val cached = json.decodeFromString<CloudFavoriteCacheData>(plainBytes.decodeToString())
                _favoriteSongIds.value = cached.likedSongIds
                _subscribedPlaylistIds.value = cached.subscribedPlaylistIds
                favoriteCloudPlaylistId = cached.favoriteCloudPlaylistId
                favoriteCacheUid = cached.uid
            } catch (e: Exception) {
                AppLogger.w("AME_CLOUD_SYNC", "Failed to load AES-256 favorite cache: ${e.message}")
            }
        }
    }

    private fun saveEncryptedFavoritesCache() {
        synchronized(favoriteCacheLock) {
            try {
                val payload = CloudFavoriteCacheData(
                    uid = favoriteCacheUid,
                    likedSongIds = _favoriteSongIds.value,
                    subscribedPlaylistIds = _subscribedPlaylistIds.value,
                    favoriteCloudPlaylistId = favoriteCloudPlaylistId,
                    updatedAt = System.currentTimeMillis()
                )
                val plainBytes = json.encodeToString(payload).encodeToByteArray()
                val iv = ByteArray(12)
                SecureRandom().nextBytes(iv)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, getOrCreateAes256Key(), GCMParameterSpec(128, iv))
                val cipherText = cipher.doFinal(plainBytes)

                val out = ByteArray(4 + iv.size + cipherText.size)
                out[0] = 'A'.code.toByte()
                out[1] = 'C'.code.toByte()
                out[2] = 'F'.code.toByte()
                out[3] = '2'.code.toByte()
                System.arraycopy(iv, 0, out, 4, iv.size)
                System.arraycopy(cipherText, 0, out, 16, cipherText.size)
                favoriteCacheFile.writeBytes(out)
            } catch (e: Exception) {
                AppLogger.w("AME_CLOUD_SYNC", "Failed to save AES-256 favorite cache: ${e.message}")
            }
        }
    }

    private fun loadPlaylists() {
        if (!playlistFile.exists()) {
            _playlists.value = emptyList()
            updateLocalMatchCache(emptyList())
            return
        }
        try {
            val content = playlistFile.readText()
            val list = json.decodeFromString<List<CustomPlaylist>>(content)
            _playlists.value = list
            updateLocalMatchCache(list)
        } catch (_: Exception) {
            _playlists.value = emptyList()
            updateLocalMatchCache(emptyList())
        }
    }

    private fun persistPlaylistsToDisk(snapshot: List<CustomPlaylist>, version: Long) {
        synchronized(playlistFileLock) {
            if (version < playlistWriteVersion.get()) return
            try {
                val content = json.encodeToString(snapshot)
                val tmpFile = File(playlistFile.parentFile, "${playlistFile.name}.tmp")
                tmpFile.writeText(content)
                if (!tmpFile.renameTo(playlistFile)) {
                    playlistFile.writeText(content)
                    tmpFile.delete()
                }
            } catch (_: Exception) {}
        }
    }

    private fun savePlaylists(
        rebuildLocalCache: Boolean = true,
        asyncDiskWrite: Boolean = false
    ) {
        val snapshot = _playlists.value
        if (rebuildLocalCache) {
            updateLocalMatchCache(snapshot)
        }
        val version = playlistWriteVersion.incrementAndGet()
        if (asyncDiskWrite) {
            persistenceScope.launch {
                persistPlaylistsToDisk(snapshot, version)
            }
        } else {
            persistPlaylistsToDisk(snapshot, version)
        }
    }

    fun createPlaylist(name: String): CustomPlaylist {
        val newPlaylist = CustomPlaylist(
            id = UUID.randomUUID().toString(),
            name = name.ifBlank { "未命名歌单" },
            category = PlaylistCategory.AME
        )
        _playlists.value = _playlists.value + newPlaylist
        savePlaylists()
        return newPlaylist
    }

    fun createCloudPlaylistRecord(cloudPlaylist: NcmUserPlaylist): CustomPlaylist {
        return saveOrUpdateSyncedPlaylist(
            ncmPlaylistId = cloudPlaylist.id,
            name = cloudPlaylist.name.ifBlank { "未命名歌单" },
            coverImgUrl = cloudPlaylist.coverImgUrl.ifBlank { null },
            songs = emptyList(),
            category = PlaylistCategory.CREATED
        )
    }

    fun saveOrUpdateSyncedPlaylist(
        ncmPlaylistId: Long,
        name: String,
        coverImgUrl: String?,
        songs: List<PlayableMedia>,
        category: PlaylistCategory? = null
    ): CustomPlaylist {
        val dtos = songs.map { PlayableMediaDTO.fromPlayableMedia(it) }
        val existing = _playlists.value.find { !it.isCloudAlbum && it.ncmPlaylistId == ncmPlaylistId }
        val resolvedCat = when {
            ncmPlaylistId == LOCAL_FOLDER_PLAYLIST_ID || ncmPlaylistId == DOWNLOADED_PLAYLIST_ID -> PlaylistCategory.AME
            category != null -> category
            existing != null -> existing.resolvedCategory
            else -> PlaylistCategory.CREATED
        }

        val updatedPlaylist = if (existing != null) {
            existing.copy(
                name = name,
                coverImgUrl = coverImgUrl ?: existing.coverImgUrl,
                songs = dtos,
                lastSyncedAt = System.currentTimeMillis(),
                category = resolvedCat
            )
        } else {
            CustomPlaylist(
                id = UUID.randomUUID().toString(),
                name = name,
                ncmPlaylistId = ncmPlaylistId,
                coverImgUrl = coverImgUrl,
                songs = dtos,
                lastSyncedAt = System.currentTimeMillis(),
                category = resolvedCat
            )
        }

        _playlists.value = if (existing != null) {
            _playlists.value.map { if (it.id == updatedPlaylist.id) updatedPlaylist else it }
        } else {
            _playlists.value + updatedPlaylist
        }
        savePlaylists()

        if (ncmPlaylistId > 0L) {
            val isFavoriteCloudPlaylist = (favoriteCloudPlaylistId != null && ncmPlaylistId == favoriteCloudPlaylistId) ||
                name.contains("喜欢的音乐") || name.contains("我喜欢的音乐")
            if (isFavoriteCloudPlaylist) {
                if (favoriteCloudPlaylistId == null) {
                    favoriteCloudPlaylistId = ncmPlaylistId
                }
                val cloudSongIds = songs.map { it.id }.toSet()
                if (cloudSongIds.isNotEmpty() || _favoriteSongIds.value.isNotEmpty()) {
                    _favoriteSongIds.value = cloudSongIds
                    saveEncryptedFavoritesCache()
                }
            }
        }

        return updatedPlaylist
    }

    fun saveOrUpdateSyncedAlbum(
        ncmAlbumId: Long,
        name: String,
        coverImgUrl: String?,
        songs: List<PlayableMedia>
    ): CustomPlaylist {
        val dtos = songs.map { PlayableMediaDTO.fromPlayableMedia(it) }
        val existing = _playlists.value.find { it.ncmAlbumId == ncmAlbumId }

        val updatedAlbum = if (existing != null) {
            existing.copy(
                name = name,
                coverImgUrl = coverImgUrl ?: existing.coverImgUrl,
                songs = dtos,
                lastSyncedAt = System.currentTimeMillis(),
                category = PlaylistCategory.SUBSCRIBED_ALBUM,
                ncmAlbumId = ncmAlbumId
            )
        } else {
            CustomPlaylist(
                id = UUID.randomUUID().toString(),
                name = name,
                ncmPlaylistId = null,
                coverImgUrl = coverImgUrl,
                songs = dtos,
                lastSyncedAt = System.currentTimeMillis(),
                category = PlaylistCategory.SUBSCRIBED_ALBUM,
                ncmAlbumId = ncmAlbumId
            )
        }

        _playlists.value = if (existing != null) {
            _playlists.value.map { if (it.id == updatedAlbum.id) updatedAlbum else it }
        } else {
            _playlists.value + updatedAlbum
        }
        savePlaylists()
        return updatedAlbum
    }

    suspend fun syncCloudFavorites(
        ncmApi: NcmApi,
        sessionManager: UserSessionManager,
        cloudPlaylists: List<NcmUserPlaylist>? = null
    ) {
        if (!sessionManager.isLoggedIn()) return
        try {
            val uid = sessionManager.getUserProfile()?.userId
                ?: ncmApi.getUserProfile()?.userId
                ?: 0L
            if (uid <= 0L) return

            val playlists = cloudPlaylists ?: runCatching { ncmApi.getUserPlaylists(uid) }.getOrNull().orEmpty()
            var cacheChanged = false

            if (favoriteCacheUid != uid) {
                favoriteCacheUid = uid
                cacheChanged = true
            }

            if (playlists.isNotEmpty()) {
                val cloudIds = playlists.map { it.id }.toSet()
                if (_subscribedPlaylistIds.value != cloudIds) {
                    _subscribedPlaylistIds.value = cloudIds
                    cacheChanged = true
                }
                val favCloudId = playlists.firstOrNull {
                    it.name.contains("喜欢的音乐") || it.name.contains("我喜欢的音乐")
                }?.id
                if (favCloudId != null && favoriteCloudPlaylistId != favCloudId) {
                    favoriteCloudPlaylistId = favCloudId
                    cacheChanged = true
                }
            }

            val likedIds = ncmApi.getLikedSongIds(uid)
            if (likedIds != null) {
                if (_favoriteSongIds.value != likedIds) {
                    _favoriteSongIds.value = likedIds
                    cacheChanged = true
                }
            } else {
                val favCloudId = favoriteCloudPlaylistId
                if (favCloudId != null) {
                    val syncedFav = _playlists.value.firstOrNull { it.ncmPlaylistId == favCloudId }
                    if (syncedFav != null && syncedFav.songs.isNotEmpty()) {
                        val syncedIds = syncedFav.songs.map { it.id }.toSet()
                        if (_favoriteSongIds.value != syncedIds) {
                            _favoriteSongIds.value = syncedIds
                            cacheChanged = true
                        }
                    }
                }
            }

            if (cacheChanged) {
                saveEncryptedFavoritesCache()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w("AME_CLOUD_SYNC", "syncCloudFavorites failed: ${e.message}")
        }
    }

    suspend fun syncAllCloudPlaylistsSilently(
        ncmApi: NcmApi,
        sessionManager: UserSessionManager
    ) {
        if (!sessionManager.isLoggedIn()) return
        try {
            val uid = sessionManager.getUserProfile()?.userId
                ?: ncmApi.getUserProfile()?.userId
                ?: 0L
            if (uid <= 0L) return

            val library = ncmApi.getUserCloudLibrary(uid)
            val allCloudPlaylists = library.createdPlaylists + library.subscribedPlaylists
            syncCloudFavorites(ncmApi, sessionManager, allCloudPlaylists)

            val createdIds = library.createdPlaylists.map { it.id }.toSet()
            val subscribedIds = library.subscribedPlaylists.map { it.id }.toSet()
            val allCloudPlaylistIds = createdIds + subscribedIds
            val albumIds = library.subscribedAlbums.map { it.id }.toSet()

            // 1. 立即同步元数据（创建歌单、收藏歌单、收藏专辑），取消手动勾选导入，自动全量纳入
            val currentList = _playlists.value.toMutableList()
            var listChanged = false

            // 清理已在云端删除或取消收藏的旧条目（仅当本次拉取返回有效数据时）
            if (allCloudPlaylistIds.isNotEmpty()) {
                val removed = currentList.removeAll { it.isCloudPlaylist && it.ncmPlaylistId !in allCloudPlaylistIds }
                if (removed) listChanged = true
            }
            if (albumIds.isNotEmpty()) {
                val removed = currentList.removeAll { it.isCloudAlbum && it.ncmAlbumId != null && it.ncmAlbumId !in albumIds }
                if (removed) listChanged = true
            }

            fun upsertCloudPlaylistMeta(item: NcmUserPlaylist, cat: PlaylistCategory) {
                val idx = currentList.indexOfFirst { !it.isCloudAlbum && it.ncmPlaylistId == item.id }
                if (idx >= 0) {
                    val existing = currentList[idx]
                    val updated = existing.copy(
                        name = item.name.ifBlank { existing.name },
                        coverImgUrl = item.coverImgUrl.ifBlank { existing.coverImgUrl },
                        category = cat,
                        description = item.description.ifBlank { existing.description },
                        tags = if (item.tags.isNotEmpty()) item.tags else existing.tags,
                        isPrivate = item.privacy == 10
                    )
                    if (updated != existing) {
                        currentList[idx] = updated
                        listChanged = true
                    }
                } else {
                    currentList.add(
                        CustomPlaylist(
                            id = UUID.randomUUID().toString(),
                            name = item.name.ifBlank { "未命名歌单" },
                            ncmPlaylistId = item.id,
                            coverImgUrl = item.coverImgUrl.ifBlank { null },
                            category = cat,
                            description = item.description,
                            tags = item.tags,
                            isPrivate = item.privacy == 10
                        )
                    )
                    listChanged = true
                }
            }

            library.createdPlaylists.forEach { upsertCloudPlaylistMeta(it, PlaylistCategory.CREATED) }
            library.subscribedPlaylists.forEach { upsertCloudPlaylistMeta(it, PlaylistCategory.SUBSCRIBED_PLAYLIST) }

            for (album in library.subscribedAlbums) {
                val idx = currentList.indexOfFirst { it.ncmAlbumId == album.id }
                if (idx >= 0) {
                    val existing = currentList[idx]
                    val updated = existing.copy(
                        name = album.name.ifBlank { existing.name },
                        coverImgUrl = album.picUrl?.ifBlank { null } ?: existing.coverImgUrl,
                        category = PlaylistCategory.SUBSCRIBED_ALBUM,
                        ncmAlbumId = album.id
                    )
                    if (updated != existing) {
                        currentList[idx] = updated
                        listChanged = true
                    }
                } else {
                    currentList.add(
                        CustomPlaylist(
                            id = UUID.randomUUID().toString(),
                            name = album.name.ifBlank { "未命名专辑" },
                            ncmPlaylistId = null,
                            coverImgUrl = album.picUrl?.ifBlank { null },
                            category = PlaylistCategory.SUBSCRIBED_ALBUM,
                            ncmAlbumId = album.id
                        )
                    )
                    listChanged = true
                }
            }

            if (listChanged) {
                _playlists.value = currentList
                savePlaylists()
            }

            // 2. 逐个同步云端歌单曲目
            val playlistTargets = library.createdPlaylists.map { it to PlaylistCategory.CREATED } +
                library.subscribedPlaylists.map { it to PlaylistCategory.SUBSCRIBED_PLAYLIST }
            for ((cloudMeta, cat) in playlistTargets) {
                try {
                    val detail = ncmApi.getPlaylistDetailAndTracks(cloudMeta.id, cloudMeta.trackCount)
                    if (detail.playlist != null || detail.tracks.isNotEmpty() || cloudMeta.trackCount == 0) {
                        saveOrUpdateSyncedPlaylist(
                            ncmPlaylistId = cloudMeta.id,
                            name = detail.playlist?.name?.ifBlank { cloudMeta.name } ?: cloudMeta.name,
                            coverImgUrl = detail.playlist?.coverImgUrl?.ifBlank { cloudMeta.coverImgUrl } ?: cloudMeta.coverImgUrl,
                            songs = detail.tracks,
                            category = cat
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLogger.w("AME_CLOUD_SYNC", "Silent sync failed for playlist ${cloudMeta.id}: ${e.message}")
                }
            }

            // 3. 逐个同步收藏专辑曲目
            for (album in library.subscribedAlbums) {
                try {
                    val tracks = ncmApi.getAlbumTracks(album.id)
                    if (tracks.isNotEmpty() || album.songCount == 0) {
                        saveOrUpdateSyncedAlbum(
                            ncmAlbumId = album.id,
                            name = album.name,
                            coverImgUrl = album.picUrl,
                            songs = tracks
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLogger.w("AME_CLOUD_SYNC", "Silent sync failed for album ${album.id}: ${e.message}")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w("AME_CLOUD_SYNC", "syncAllCloudPlaylistsSilently failed: ${e.message}")
        }
    }

    fun isFavoriteCloudPlaylist(playlist: CustomPlaylist): Boolean {
        val ncmId = playlist.ncmPlaylistId ?: return false
        if (ncmId <= 0L || playlist.isCloudAlbum) return false
        return (favoriteCloudPlaylistId != null && ncmId == favoriteCloudPlaylistId) ||
            playlist.name.contains("喜欢的音乐") ||
            playlist.name.contains("我喜欢的音乐")
    }

    fun renamePlaylist(playlistId: String, newName: String) {
        _playlists.value = _playlists.value.map { playlist ->
            if (playlist.id == playlistId) {
                playlist.copy(name = newName.ifBlank { playlist.name })
            } else playlist
        }
        savePlaylists()
    }

    fun updatePlaylistInfo(
        playlistId: String,
        name: String,
        description: String,
        tags: List<String>,
        coverImgUrl: String? = null
    ): CustomPlaylist? {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) return null
        val safeDesc = description.take(1000)
        val safeTags = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(3)
        var updatedItem: CustomPlaylist? = null
        _playlists.value = _playlists.value.map { playlist ->
            if (playlist.id == playlistId) {
                val next = playlist.copy(
                    name = trimmedName,
                    description = safeDesc,
                    tags = safeTags,
                    coverImgUrl = coverImgUrl ?: playlist.coverImgUrl
                )
                updatedItem = next
                next
            } else playlist
        }
        if (updatedItem != null) {
            savePlaylists()
        }
        return updatedItem
    }

    fun setPlaylistPrivacy(playlistId: String, isPrivate: Boolean): CustomPlaylist? {
        var updatedItem: CustomPlaylist? = null
        _playlists.value = _playlists.value.map { playlist ->
            if (playlist.id == playlistId) {
                val next = playlist.copy(isPrivate = isPrivate)
                updatedItem = next
                next
            } else playlist
        }
        if (updatedItem != null) {
            savePlaylists()
        }
        return updatedItem
    }

    fun setPlaylistAutoDownload(playlistId: String, enabled: Boolean): CustomPlaylist? {
        var updatedItem: CustomPlaylist? = null
        _playlists.value = _playlists.value.map { playlist ->
            if (playlist.id == playlistId) {
                val next = playlist.copy(autoDownloadEnabled = enabled)
                updatedItem = next
                next
            } else playlist
        }
        if (updatedItem != null) {
            savePlaylists()
        }
        return updatedItem
    }

    fun setSongAutoDownloadExcluded(playlistId: String, songId: String, excluded: Boolean): CustomPlaylist? {
        val normalized = songId.trim()
        if (normalized.isEmpty()) return null
        var updatedItem: CustomPlaylist? = null
        _playlists.value = _playlists.value.map { playlist ->
            if (playlist.id == playlistId) {
                val nextExcluded = if (excluded) {
                    playlist.excludedAutoDownloadSongIds + normalized
                } else {
                    playlist.excludedAutoDownloadSongIds - normalized
                }
                val next = playlist.copy(excludedAutoDownloadSongIds = nextExcluded)
                updatedItem = next
                next
            } else playlist
        }
        if (updatedItem != null) {
            savePlaylists()
        }
        return updatedItem
    }

    fun reorderSongsInPlaylist(playlistId: String, orderedSongs: List<PlayableMediaDTO>): CustomPlaylist? {
        var updatedItem: CustomPlaylist? = null
        _playlists.value = _playlists.value.map { playlist ->
            if (playlist.id == playlistId) {
                val next = playlist.copy(songs = orderedSongs)
                updatedItem = next
                next
            } else playlist
        }
        if (updatedItem != null) {
            savePlaylists()
        }
        return updatedItem
    }

    fun sortSongsInPlaylist(playlistId: String, sortMode: PlaylistSortMode): CustomPlaylist? {
        val target = _playlists.value.firstOrNull { it.id == playlistId } ?: return null
        val sorted = when (sortMode) {
            PlaylistSortMode.TITLE_ASC -> target.songs.sortedBy { it.title.lowercase() }
            PlaylistSortMode.TITLE_DESC -> target.songs.sortedByDescending { it.title.lowercase() }
            PlaylistSortMode.ARTIST_ASC -> target.songs.sortedWith(
                compareBy<PlayableMediaDTO> { it.artist.lowercase() }.thenBy { it.title.lowercase() }
            )
            PlaylistSortMode.ALBUM_ASC -> target.songs.sortedWith(
                compareBy<PlayableMediaDTO> { it.album.lowercase() }.thenBy { it.title.lowercase() }
            )
            PlaylistSortMode.REVERSE -> target.songs.reversed()
        }
        return reorderSongsInPlaylist(playlistId, sorted)
    }

    fun deletePlaylist(playlistId: String) {
        _playlists.value = _playlists.value.filterNot { it.id == playlistId }
        savePlaylists()
    }

    fun deletePlaylists(playlistIds: Set<String>): Int {
        if (playlistIds.isEmpty()) return 0
        val before = _playlists.value.size
        _playlists.value = _playlists.value.filterNot { it.id in playlistIds }
        val removed = before - _playlists.value.size
        if (removed > 0) {
            savePlaylists()
        }
        return removed
    }

    fun reorderPlaylist(fromIndex: Int, toIndex: Int, persistAsync: Boolean = false): Boolean {
        val current = _playlists.value
        if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) {
            return false
        }
        val mutable = current.toMutableList()
        val item = mutable.removeAt(fromIndex)
        mutable.add(toIndex, item)
        _playlists.value = mutable
        savePlaylists(rebuildLocalCache = false, asyncDiskWrite = persistAsync)
        return true
    }

    fun setPlaylistOrder(orderedIds: List<String>, persistAsync: Boolean = false): Boolean {
        val current = _playlists.value
        if (current.size <= 1 || orderedIds.isEmpty()) return false
        val byId = current.associateBy { it.id }
        val reordered = ArrayList<CustomPlaylist>(current.size)
        val seen = HashSet<String>(current.size)
        for (id in orderedIds) {
            val item = byId[id]
            if (item != null && seen.add(id)) {
                reordered.add(item)
            }
        }
        for (item in current) {
            if (seen.add(item.id)) {
                reordered.add(item)
            }
        }
        if (reordered.map { it.id } == current.map { it.id }) return false
        _playlists.value = reordered
        savePlaylists(rebuildLocalCache = false, asyncDiskWrite = persistAsync)
        return true
    }

    fun addSongToPlaylist(playlistId: String, song: PlayableMedia) {
        addSongsToPlaylist(playlistId, listOf(song))
    }

    /**
     * 为本地曲目在已同步的云端歌单/专辑中反向匹配对应的云端歌曲条目（用于保留云端 ID 与元数据）。
     */
    private fun findCloudSongMatchForLocal(local: PlayableMedia.LocalNcm): PlayableMediaDTO? {
        val cloudLists = _playlists.value.filter { it.isCloudPlaylist || it.isCloudAlbum }
        if (cloudLists.isEmpty()) return null

        val uriHashId = local.uri.hashCode().toString()
        val parsedId = local.id.toLongOrNull()?.takeIf { it > 0L && local.id != uriHashId }
        if (parsedId != null) {
            val idStr = parsedId.toString()
            for (pl in cloudLists) {
                pl.songs.firstOrNull { it.id == idStr || it.cloudSongId == parsedId }?.let { return it }
            }
        }

        // 按文件名 / 歌名与歌手构造候选匹配键，与正向本地匹配保持一致
        val candidatePairs = mutableListOf<Pair<String, String>>()
        if (local.artist.isNotBlank()) {
            candidatePairs.add(local.title to local.artist)
        }
        val hyphenParts = local.title.split(" - ", limit = 2)
        if (hyphenParts.size == 2) {
            candidatePairs.add(hyphenParts[1].trim() to hyphenParts[0].trim())
            candidatePairs.add(hyphenParts[0].trim() to hyphenParts[1].trim())
        }
        candidatePairs.add(local.title to "")

        val l1Keys = candidatePairs.map { (t, a) -> layer1Key(t, a) }.toSet()
        val l2Keys = candidatePairs.map { (t, a) -> layer2Key(t, a) }.toSet()
        val l3Keys = candidatePairs.map { (t, a) -> layer3Key(t, a) }.toSet()
        val l4Keys = candidatePairs.map { (t, a) -> layer4Key(t, a) }.toSet()

        for (pl in cloudLists) {
            for (song in pl.songs) {
                val songCloudId = song.cloudSongId ?: song.id.toLongOrNull()?.takeIf { it > 0L } ?: continue
                if (songCloudId <= 0L) continue
                val k1 = layer1Key(song.title, song.artist)
                if (k1 in l1Keys) return song
                val k2 = layer2Key(song.title, song.artist)
                if (k2 in l2Keys) return song
                val k3 = layer3Key(song.title, song.artist)
                if (k3 in l3Keys) return song
                val k4 = layer4Key(song.title, song.artist)
                if (k4 in l4Keys) return song
            }
        }
        return null
    }

    /**
     * 移入歌单前补全/保留曲目的云端 ID 与匹配元数据，确保进入新歌单后依然能够匹配歌词、封面与云端信息。
     */
    fun prepareSongDtoForPlaylist(song: PlayableMedia): PlayableMediaDTO {
        val resolvedCloudId = resolveCloudSongId(song)
        return when (song) {
            is PlayableMedia.Online -> PlayableMediaDTO.fromPlayableMedia(song, resolvedCloudId)
            is PlayableMedia.LocalNcm -> {
                val matchedCloud = if (resolvedCloudId != null) findCloudSongMatchForLocal(song) else null
                val enriched = if (resolvedCloudId != null) {
                    song.copy(
                        id = resolvedCloudId.toString(),
                        coverUrl = song.coverUrl ?: matchedCloud?.coverUrl,
                        albumId = song.albumId.takeIf { it > 0L } ?: (matchedCloud?.albumId ?: 0L),
                        artistsList = song.artistsList.ifEmpty { matchedCloud?.artistsList.orEmpty() }
                    )
                } else {
                    song
                }
                PlayableMediaDTO.fromPlayableMedia(enriched, resolvedCloudId)
            }
        }
    }

    fun addSongsToPlaylist(playlistId: String, songs: List<PlayableMedia>): Int {
        if (songs.isEmpty()) return 0
        val targetPlaylist = _playlists.value.find { it.id == playlistId } ?: return 0
        // 严禁将包含本地未匹配曲目的集合移入云端歌单
        if (targetPlaylist.isCloudPlaylist && !canAddAllToCloudPlaylist(songs)) {
            return 0
        }
        var addedCount = 0
        _playlists.value = _playlists.value.map { playlist ->
            if (playlist.id == playlistId) {
                val existingIds = playlist.songs.map { it.id }.toMutableSet()
                val toAppend = ArrayList<PlayableMediaDTO>(songs.size)
                for (song in songs) {
                    val dto = prepareSongDtoForPlaylist(song)
                    if (existingIds.add(dto.id)) {
                        toAppend.add(dto)
                    }
                }
                addedCount = toAppend.size
                if (toAppend.isEmpty()) playlist else playlist.copy(songs = playlist.songs + toAppend)
            } else {
                playlist
            }
        }
        if (addedCount > 0) {
            savePlaylists()
        }
        return addedCount
    }

    /**
     * 解析曲目对应的网易云云端歌曲 UID：
     * - 在线曲目：正数 ID 即有效云端 UID
     * - 本地 NCM / 已嵌入网易云元数据 / 已下载库 / 已保留云端 ID / 可在已同步云端歌单中匹配的曲目：返回对应正数云端 UID
     * - 普通本地未匹配文件：返回 null（不可移入云端歌单）
     */
    fun resolveCloudSongId(media: PlayableMedia): Long? {
        return when (media) {
            is PlayableMedia.Online -> media.id.toLongOrNull()?.takeIf { it > 0L }
            is PlayableMedia.LocalNcm -> {
                val uriHashId = media.uri.hashCode().toString()
                val parsedId = media.id.toLongOrNull()?.takeIf { it > 0L }
                when {
                    media.hasEmbeddedNcmMetadata && parsedId != null -> parsedId
                    media.isNcm && parsedId != null && media.id != uriHashId -> parsedId
                    else -> {
                        val inDownloaded = parsedId != null && media.id != uriHashId && _playlists.value
                            .find { it.ncmPlaylistId == DOWNLOADED_PLAYLIST_ID }
                            ?.songs
                            ?.any { it.id == media.id && it.uri == media.uri } == true
                        if (inDownloaded) {
                            parsedId
                        } else {
                            // 检查是否在已有歌单中保留了 cloudSongId，或能在已同步云端歌单/专辑中匹配到云端 ID
                            val preservedInPlaylist = _playlists.value
                                .asSequence()
                                .flatMap { it.songs.asSequence() }
                                .firstOrNull { it.isLocal && it.uri == media.uri && (it.cloudSongId ?: 0L) > 0L }
                                ?.cloudSongId
                            if (preservedInPlaylist != null) {
                                preservedInPlaylist
                            } else {
                                val matched = findCloudSongMatchForLocal(media)
                                matched?.cloudSongId ?: matched?.id?.toLongOrNull()?.takeIf { it > 0L }
                            }
                        }
                    }
                }
            }
        }
    }

    fun findUnmatchedLocalSongs(songs: List<PlayableMedia>): List<PlayableMedia> {
        return songs.filter { resolveCloudSongId(it) == null }
    }

    fun canAddAllToCloudPlaylist(songs: List<PlayableMedia>): Boolean {
        if (songs.isEmpty()) return false
        return songs.all { resolveCloudSongId(it) != null }
    }

    fun removeSongFromPlaylist(playlistId: String, songId: String) {
        _playlists.value = _playlists.value.map { playlist ->
            if (playlist.id == playlistId) {
                playlist.copy(songs = playlist.songs.filterNot { it.id == songId })
            } else playlist
        }
        savePlaylists()
    }

    /**
     * 当用户为本地音频文件手动嵌入网易云 UID 与元数据后，即时同步本地扫描歌单及各本地歌单中的对应条目，
     * 并刷新本地 UID 匹配缓存，以便云端歌单可立即精准识别。
     */
    fun updateLocalTrackMetadata(targetUri: String, updatedMedia: PlayableMedia.LocalNcm): Boolean {
        val updatedDto = PlayableMediaDTO.fromPlayableMedia(updatedMedia)
        var changed = false
        val newList = _playlists.value.map { playlist ->
            val hasMatch = playlist.songs.any { it.isLocal && it.uri == targetUri }
            if (hasMatch) {
                changed = true
                playlist.copy(
                    songs = playlist.songs.map { dto ->
                        if (dto.isLocal && dto.uri == targetUri) updatedDto else dto
                    }
                )
            } else {
                playlist
            }
        }
        if (changed) {
            _playlists.value = newList
            savePlaylists()
            updateLocalMatchCache(newList)
        }
        return changed
    }

    fun isFavorite(songId: String): Boolean {
        return _favoriteSongIds.value.contains(songId)
    }

    fun setFavorite(songId: String, isFav: Boolean) {
        val current = _favoriteSongIds.value
        val updated = if (isFav) current + songId else current - songId
        if (updated != current) {
            _favoriteSongIds.value = updated
            saveEncryptedFavoritesCache()
        }
    }

    fun toggleFavorite(song: PlayableMedia): Boolean {
        val nextFav = !_favoriteSongIds.value.contains(song.id)
        setFavorite(song.id, nextFav)
        val favCloudId = favoriteCloudPlaylistId
        if (favCloudId != null && favCloudId > 0L) {
            val cloudFavPlaylist = _playlists.value.find { it.ncmPlaylistId == favCloudId }
            if (cloudFavPlaylist != null) {
                if (nextFav) {
                    addSongToPlaylist(cloudFavPlaylist.id, song)
                } else {
                    removeSongFromPlaylist(cloudFavPlaylist.id, song.id)
                }
            }
        }
        return nextFav
    }

    /**
     * 在所有本地与已同步歌单中检索歌曲（匹配歌名、歌手、专辑）。
     */
    fun searchSongsInPlaylists(query: String): List<PlaylistSongMatch> {
        val q = query.trim().lowercase()
        if (q.isBlank()) return emptyList()

        val results = mutableListOf<PlaylistSongMatch>()
        val seenUniqueKeys = mutableSetOf<String>()

        for (playlist in _playlists.value) {
            for (song in playlist.songs) {
                val matches = song.title.lowercase().contains(q) ||
                        song.artist.lowercase().contains(q) ||
                        song.album.lowercase().contains(q) ||
                        (song.transName?.lowercase()?.contains(q) == true) ||
                        (song.alias?.lowercase()?.contains(q) == true)
                if (matches) {
                    val uniqueKey = "${playlist.id}:${song.id}"
                    if (seenUniqueKeys.add(uniqueKey)) {
                        results.add(PlaylistSongMatch(song = song, playlistId = playlist.id, playlistName = playlist.name))
                    }
                }
            }
        }
        return results
    }
}

/**
 * 跨歌单搜索结果匹配模型。
 */
data class PlaylistSongMatch(
    val song: PlayableMediaDTO,
    val playlistId: String,
    val playlistName: String
)
