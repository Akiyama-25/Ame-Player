package Akari.NCM.player.api

import Akari.NCM.player.core.*
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.data.UserSessionManager
import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.plugin
import io.ktor.client.request.*
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.http.content.ByteArrayContent
import io.ktor.serialization.kotlinx.json.*
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import javax.inject.Inject
import javax.inject.Singleton

private val JsonElement?.asJsonObjectOrNull: JsonObject?
    get() = this as? JsonObject

private val JsonElement?.asJsonArrayOrNull: JsonArray?
    get() = this as? JsonArray

data class ResolvedSongUrl(
    val url: String,
    val gain: Float? = null,
    val peak: Float? = null,
    val bitrate: Int? = null,
    val sampleRate: Int? = null,
    val formatType: String? = null,
    val level: String? = null,
    val size: Long? = null,
    val md5: String? = null,
    val isFreeTrial: Boolean = false,
    val vdDb: Float? = null,
    val durationMs: Long? = null,
    val bitrateBps: Int? = null
) {
    val fileSignature: String
        get() = when {
            !md5.isNullOrBlank() -> "md5:$md5"
            size != null && size > 0L -> "size:$size"
            else -> ""
        }

    val effectiveDurationMs: Long?
        get() = durationMs?.takeIf { it > 0L }
            ?: run {
                val bytes = size?.takeIf { it > 0L } ?: return@run null
                val bps = bitrateBps?.takeIf { it > 0 }
                    ?: bitrate?.takeIf { it > 0 }?.times(1000)
                    ?: return@run null
                ((bytes * 8_000L) / bps.toLong()).takeIf { it > 0L }
            }
}

data class AvailableSongQuality(
    val quality: QualityLevel,
    val bitrateBps: Int = 0,
    val sampleRateHz: Int = 0,
    val fileSizeBytes: Long = 0L
) {
    val bitrateKbps: Int
        get() = if (bitrateBps > 0) bitrateBps / 1000 else 0
}

@Singleton
class NcmApi @Inject constructor(
    internal val sessionManager: UserSessionManager? = null,
    internal val directClient: NeteaseDirectClient = NeteaseDirectClient(sessionManager)
) {
    private val baseUrl: String
        get() = sessionManager?.getApiBaseUrl() ?: UserSessionManager.DEFAULT_API_BASE_URL

    val isDirectMode: Boolean
        get() {
            val url = sessionManager?.getApiBaseUrl() ?: UserSessionManager.DEFAULT_API_BASE_URL
            return url.isBlank() || url.contains("music.163.com")
        }

    private val jsonSerializer = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    // 歌单/搜索/详情接口返回的基础档位 vd 机会缓存 (songId -> (field -> rawVd))，零额外请求提升 Tier 1 命中率
    private val songDetailVdCache = java.util.concurrent.ConcurrentHashMap<String, Map<String, Double>>()
    private val songMvIdCache = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val songDynamicCoverCache = java.util.concurrent.ConcurrentHashMap<String, OptionalDynamicCover>()

    private data class OptionalDynamicCover(val value: SongDynamicCover?)

    @OptIn(DelicateCoroutinesApi::class)
    internal val client = HttpClient(OkHttp) {
        install(ContentNegotiation) {
            json(jsonSerializer)
        }
        defaultRequest {
            header("User-Agent", "AmePlayer/1.0")
            header("Accept", "application/json")
        }
    }.apply {
        // 动态标头拦截器：若请求未显式配置 Cookie，抓取洗净后的合法 Cookie Header
        plugin(HttpSend).intercept { request ->
            if (!request.headers.contains("Cookie")) {
                val rawCookie = sessionManager?.getCookie()
                val cleanCookie = UserSessionManager.cleanCookieString(rawCookie ?: "")
                if (cleanCookie.isNotBlank()) {
                    request.headers.append("Cookie", cleanCookie)
                }
            }
            execute(request)
        }
    }

    init {
        // 启动时自动静默刷新已登录用户 Profile 信息
        if (sessionManager?.isLoggedIn() == true) {
            GlobalScope.launch(Dispatchers.IO) {
                try {
                    getUserProfile()
                } catch (_: Exception) {}
            }
        }
    }

    private suspend fun searchCloudRaw(keyword: String, type: Int, limit: Int, offset: Int): JsonObject? {
        if (keyword.isBlank()) return null
        if (isDirectMode) {
            try {
                val payload = buildJsonObject {
                    put("s", keyword.trim())
                    put("type", type)
                    put("limit", limit)
                    put("offset", offset)
                    put("total", true)
                }.toString()
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_CLOUDSEARCH,
                    NeteaseEndpoints.PATH_EAPI_CLOUDSEARCH,
                    payload
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val res = json?.get("result")?.asJsonObjectOrNull ?: json
                if (res != null) return res
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_NCM_API", "Direct search type=$type failed: ${e.message}")
            }
        }
        return try {
            val url = if (baseUrl.isNotBlank()) "$baseUrl/cloudsearch" else "$baseUrl/search"
            val response = try {
                client.get(url) {
                    parameter("keywords", keyword.trim())
                    parameter("type", type)
                    parameter("limit", limit)
                    parameter("offset", offset)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                client.get("$baseUrl/search") {
                    parameter("keywords", keyword.trim())
                    parameter("type", type)
                    parameter("limit", limit)
                    parameter("offset", offset)
                }
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            json?.get("result")?.asJsonObjectOrNull ?: json
        } catch (_: Exception) {
            null
        }
    }

    suspend fun searchSongs(keyword: String, limit: Int = 30, offset: Int = 0): List<PlayableMedia.Online> {
        val json = searchCloudRaw(keyword, type = 1, limit = limit, offset = offset) ?: return emptyList()
        val songs = json["songs"]?.jsonArray ?: return emptyList()
        return songs.mapNotNull { parseSong(it.asJsonObjectOrNull) }
    }

    suspend fun searchAlbums(keyword: String, limit: Int = 30, offset: Int = 0): List<NcmAlbum> {
        val json = searchCloudRaw(keyword, type = 10, limit = limit, offset = offset) ?: return emptyList()
        val albums = json["albums"]?.jsonArray ?: return emptyList()
        return albums.mapNotNull { parseAlbum(it.asJsonObjectOrNull) }
    }

    suspend fun searchArtists(keyword: String, limit: Int = 30, offset: Int = 0): List<NcmArtist> {
        val json = searchCloudRaw(keyword, type = 100, limit = limit, offset = offset) ?: return emptyList()
        val artists = json["artists"]?.jsonArray ?: return emptyList()
        return artists.mapNotNull { parseArtist(it.asJsonObjectOrNull) }
    }

    suspend fun searchLyrics(keyword: String, limit: Int = 30, offset: Int = 0): List<PlayableMedia.Online> {
        val json = searchCloudRaw(keyword, type = 1006, limit = limit, offset = offset) ?: return emptyList()
        val songs = json["songs"]?.jsonArray ?: return emptyList()
        val htmlTagRegex = Regex("</?b>", RegexOption.IGNORE_CASE)
        val timestampRegex = Regex("\\[\\d+:\\d+(?:[.:]\\d+)?\\]")
        return songs.mapNotNull { element ->
            val obj = element.asJsonObjectOrNull ?: return@mapNotNull null
            val lyricsArray = obj["lyrics"]?.jsonArray
                ?: obj["lyrics"]?.asJsonObjectOrNull?.get("txt")?.jsonPrimitive?.contentOrNull
                    ?.lines()?.let { JsonArray(it.map { line -> JsonPrimitive(line) }) }
            val rawLines = lyricsArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
            val highlighted = rawLines.filter { it.contains("<b>", ignoreCase = true) }
            val pickedLines = (if (highlighted.isNotEmpty()) highlighted else rawLines.take(1))
                .map { line ->
                    line.replace(htmlTagRegex, "")
                        .replace(timestampRegex, "")
                        .trim()
                }
                .filter { it.isNotBlank() }
            val cleanLyric = pickedLines.take(2).joinToString(" / ").takeIf { it.isNotBlank() }
            parseSong(obj, matchedLyric = cleanLyric)
        }
    }

    /**
     * 混合搜索模式（默认模式）：
     * - 单曲（包含歌词命中，优先歌曲名匹配）限制展示 10 首；
     * - 专辑限制展示 5 个；
     * - 歌手仅在名称匹配时展示。
     */
    suspend fun searchMixed(keyword: String): NcmMixedSearchResult = coroutineScope {
        if (keyword.isBlank()) return@coroutineScope NcmMixedSearchResult()

        val songsDeferred = async { searchSongs(keyword, limit = 10, offset = 0) }
        val lyricsDeferred = async { searchLyrics(keyword, limit = 10, offset = 0) }
        val albumsDeferred = async { searchAlbums(keyword, limit = 5, offset = 0) }
        val artistsDeferred = async { searchArtists(keyword, limit = 5, offset = 0) }

        val directSongs = songsDeferred.await()
        val lyricSongs = lyricsDeferred.await()
        val rawAlbums = albumsDeferred.await()
        val rawArtists = artistsDeferred.await()

        val lyricMap = lyricSongs.associateBy { it.id }

        // 单曲组合：优先歌曲名匹配，歌词命中补充，按 id 去重，最多 10 首
        val combinedSongs = mutableListOf<PlayableMedia.Online>()
        val seenIds = mutableSetOf<String>()
        for (s in directSongs) {
            if (seenIds.add(s.id)) {
                val matched = lyricMap[s.id]?.matchedLyric
                combinedSongs.add(
                    if (s.matchedLyric.isNullOrBlank() && !matched.isNullOrBlank()) {
                        s.copy(matchedLyric = matched)
                    } else s
                )
            }
        }
        for (s in lyricSongs) {
            if (combinedSongs.size >= 10) break
            if (seenIds.add(s.id)) {
                combinedSongs.add(s)
            }
        }
        val finalSongs = combinedSongs.take(10)

        // 专辑限制 5 个
        val finalAlbums = rawAlbums.take(5)

        // 歌手：仅在名称或别名包含关键词时展示
        val q = keyword.trim().lowercase()
        val matchedArtists = rawArtists.filter { artist ->
            artist.name.lowercase().contains(q) ||
            artist.alias.any { it.lowercase().contains(q) } ||
            (artist.trans?.lowercase()?.contains(q) == true)
        }.take(2)

        NcmMixedSearchResult(
            songs = finalSongs,
            albums = finalAlbums,
            artists = matchedArtists
        )
    }

    suspend fun getAlbumTracks(albumId: Long): List<PlayableMedia.Online> {
        if (isDirectMode) {
            try {
                val body = directClient.postEapi(
                    client,
                    "${NeteaseEndpoints.HOST_SERVICE}/eapi/v1/album/$albumId",
                    "/api/v1/album/$albumId",
                    "{}"
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val songs = json?.get("songs")?.jsonArray
                if (songs != null) {
                    val list = songs.mapNotNull { parseSong(it.asJsonObjectOrNull) }
                    if (list.isNotEmpty()) return list
                }
            } catch (_: Exception) {}
        }
        return try {
            val response = client.get("$baseUrl/album") {
                parameter("id", albumId)
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            val songs = json?.get("songs")?.jsonArray ?: return emptyList()
            songs.mapNotNull { parseSong(it.asJsonObjectOrNull) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun getArtistTopSongs(artistId: Long): List<PlayableMedia.Online> {
        if (isDirectMode) {
            try {
                val body = directClient.postEapi(
                    client,
                    "${NeteaseEndpoints.HOST_SERVICE}/eapi/artist/top/song",
                    "/api/artist/top/song",
                    buildJsonObject { put("id", artistId) }.toString()
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val songs = json?.get("songs")?.jsonArray
                if (songs != null) {
                    val list = songs.mapNotNull { parseSong(it.asJsonObjectOrNull) }
                    if (list.isNotEmpty()) return list
                }
            } catch (_: Exception) {}
        }
        return try {
            val response = client.get("$baseUrl/artist/top/song") {
                parameter("id", artistId)
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            val songs = json?.get("songs")?.jsonArray ?: return emptyList()
            songs.mapNotNull { parseSong(it.asJsonObjectOrNull) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun getArtistSongs(
        artistId: Long,
        limit: Int = 50,
        offset: Int = 0
    ): Pair<List<PlayableMedia.Online>, Boolean> {
        var parsedSongs: List<PlayableMedia.Online>? = null
        var hasMore = false

        if (isDirectMode) {
            try {
                val payload = buildJsonObject {
                    put("id", artistId)
                    put("order", "hot")
                    put("limit", limit)
                    put("offset", offset)
                    put("private_cloud", true)
                    put("work_type", 1)
                }.toString()
                val body = directClient.postEapi(
                    client,
                    "${NeteaseEndpoints.HOST_SERVICE}/eapi/v1/artist/songs",
                    "/api/v1/artist/songs",
                    payload
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val songs = json?.get("songs")?.jsonArray
                if (songs != null) {
                    parsedSongs = songs.mapNotNull { parseSong(it.asJsonObjectOrNull) }
                    hasMore = json["more"]?.jsonPrimitive?.booleanOrNull ?: false
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_NCM_API", "Direct getArtistSongs failed: ${e.message}")
            }
        }

        if (parsedSongs == null) {
            try {
                val response = client.get("$baseUrl/artist/songs") {
                    parameter("id", artistId)
                    parameter("order", "hot")
                    parameter("limit", limit)
                    parameter("offset", offset)
                }
                val body = response.bodyAsText()
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val songs = json?.get("songs")?.jsonArray
                if (songs != null) {
                    parsedSongs = songs.mapNotNull { parseSong(it.asJsonObjectOrNull) }
                    hasMore = json["more"]?.jsonPrimitive?.booleanOrNull ?: false
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }

        var list = parsedSongs ?: emptyList()
        if (list.isEmpty() && offset == 0) {
            val top = getArtistTopSongs(artistId)
            return top to false
        }

        val missingCoverIds = list.filter { it.coverUrl.isNullOrBlank() }.map { it.id }
        if (missingCoverIds.isNotEmpty()) {
            val details = try {
                getSongDetails(missingCoverIds)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                emptyList()
            }
            if (details.isNotEmpty()) {
                val detailMap = details.associateBy { it.id }
                list = list.map { song ->
                    val d = detailMap[song.id]
                    if (d != null && song.coverUrl.isNullOrBlank()) {
                        song.copy(
                            coverUrl = d.coverUrl ?: song.coverUrl,
                            albumId = if (song.albumId == 0L) d.albumId else song.albumId,
                            album = song.album.ifBlank { d.album }
                        )
                    } else song
                }
            }
        }

        return list to hasMore
    }

    suspend fun getArtistAlbums(
        artistId: Long,
        limit: Int = 30,
        offset: Int = 0
    ): Pair<List<NcmAlbum>, Boolean> {
        if (isDirectMode) {
            try {
                val payload = buildJsonObject {
                    put("limit", limit)
                    put("offset", offset)
                    put("total", true)
                }.toString()
                val body = directClient.postEapi(
                    client,
                    "${NeteaseEndpoints.HOST_SERVICE}/eapi/artist/albums/$artistId",
                    "/api/artist/albums/$artistId",
                    payload
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val hotAlbums = json?.get("hotAlbums")?.jsonArray
                if (hotAlbums != null) {
                    val list = hotAlbums.mapNotNull { parseAlbum(it.asJsonObjectOrNull) }
                    val more = json["more"]?.jsonPrimitive?.booleanOrNull ?: false
                    return list to more
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_NCM_API", "Direct getArtistAlbums failed: ${e.message}")
            }
        }
        return try {
            val response = client.get("$baseUrl/artist/album") {
                parameter("id", artistId)
                parameter("limit", limit)
                parameter("offset", offset)
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            val hotAlbums = json?.get("hotAlbums")?.jsonArray ?: return emptyList<NcmAlbum>() to false
            val list = hotAlbums.mapNotNull { parseAlbum(it.asJsonObjectOrNull) }
            val more = json["more"]?.jsonPrimitive?.booleanOrNull ?: false
            list to more
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            emptyList<NcmAlbum>() to false
        }
    }

    suspend fun getSongDetails(songIds: List<String>): List<PlayableMedia.Online> {
        if (songIds.isEmpty()) return emptyList()
        val results = mutableListOf<PlayableMedia.Online>()
        val chunkSize = 200
        for (i in songIds.indices step chunkSize) {
            val chunk = songIds.subList(i, minOf(i + chunkSize, songIds.size))
            var chunkResult: List<PlayableMedia.Online>? = null
            if (isDirectMode) {
                try {
                    val cArray = buildJsonArray {
                        chunk.forEach { idStr ->
                            val idLong = idStr.toLongOrNull()
                            if (idLong != null) {
                                add(buildJsonObject { put("id", idLong) })
                            }
                        }
                    }.toString()
                    val payload = buildJsonObject {
                        put("c", cArray)
                    }.toString()
                    val body = directClient.postEapi(
                        client,
                        NeteaseEndpoints.URL_EAPI_SONG_DETAIL,
                        NeteaseEndpoints.PATH_EAPI_SONG_DETAIL,
                        payload
                    )
                    val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                    val songs = json?.get("songs")?.jsonArray
                    if (songs != null) {
                        val list = songs.mapNotNull { parseSong(it.asJsonObjectOrNull) }
                        if (list.isNotEmpty()) chunkResult = list
                    }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    AppLogger.w("AME_NCM_API", "Direct getSongDetails failed: ${e.message}")
                }
            }
            if (chunkResult == null) {
                chunkResult = try {
                    val response = client.get("$baseUrl/song/detail") {
                        parameter("ids", chunk.joinToString(","))
                    }
                    val body = response.bodyAsText()
                    val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                    val songs = json?.get("songs")?.jsonArray
                    songs?.mapNotNull { parseSong(it.asJsonObjectOrNull) } ?: emptyList()
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    emptyList()
                }
            }
            results.addAll(chunkResult)
        }
        return results
    }

    /**
     * 获取歌曲播放链接与音频特征元数据 (从指定音质或当前账号有效音质向下逐级递减尝试，绝不向上越级)
     */
    suspend fun getSongUrlDetails(
        song: PlayableMedia.Online,
        quality: QualityLevel? = null
    ): ResolvedSongUrl? {
        val targetQuality = quality ?: sessionManager?.getEffectiveQualityLevel() ?: QualityLevel.EXHIGH
        val specialFallbackTarget = sessionManager?.getSpecialQualityFallbackTarget() ?: QualityLevel.DEFAULT_SPECIAL_FALLBACK
        AppLogger.i("[AME_ONLINE_PLAY]", ">>> Requesting song URL for songId='${song.id}', title='${song.title}' (targetQuality=${targetQuality.value}, specialFallback=${specialFallbackTarget.value}, isDirectMode=$isDirectMode)")

        val qualitiesToTry = qualityFallbackOrder(targetQuality, specialFallbackTarget)

        var trialFallbackUrl: ResolvedSongUrl? = null

        if (isDirectMode) {
            for (q in qualitiesToTry) {
                try {
                    val startTime = System.currentTimeMillis()
                    // 仅无损及高规格音质传递 flac，有损规格与 vivid 声明 mp3
                    val encodeType = when (q) {
                        QualityLevel.STANDARD, QualityLevel.EXHIGH, QualityLevel.VIVID -> "mp3"
                        else -> "flac"
                    }
                    val payload = buildJsonObject {
                        put("ids", "[${song.id}]")
                        put("level", q.value)
                        put("encodeType", encodeType)
                        if (q == QualityLevel.SKY) {
                            put("immerseType", "c51")
                        }
                    }.toString()
                    val body = if (q == QualityLevel.VIVID) {
                        directClient.postEapi(
                            client,
                            NeteaseEndpoints.URL_EAPI_SONG_URL,
                            NeteaseEndpoints.PATH_EAPI_SONG_URL,
                            payload,
                            cookieSuffix = NeteaseDirectClient.ANDROID_VIVID_COOKIE
                        )
                    } else {
                        directClient.postEapi(
                            client,
                            NeteaseEndpoints.URL_EAPI_SONG_URL,
                            NeteaseEndpoints.PATH_EAPI_SONG_URL,
                            payload
                        )
                    }
                    val cost = System.currentTimeMillis() - startTime
                    val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                    val data = json?.get("data")?.jsonArray?.firstOrNull()?.asJsonObjectOrNull
                    val url = data?.get("url")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    val gain = data?.get("gain")?.jsonPrimitive?.doubleOrNull?.toFloat()
                    val peak = data?.get("peak")?.jsonPrimitive?.doubleOrNull?.toFloat()
                    val br = data?.get("br")?.jsonPrimitive?.intOrNull
                    val bitrateKbps = if (br != null && br > 0) br / 1000 else null
                    val sr = data?.get("sr")?.jsonPrimitive?.intOrNull
                    val type = data?.get("type")?.jsonPrimitive?.contentOrNull
                    val level = data?.get("level")?.jsonPrimitive?.contentOrNull ?: q.value
                    val size = data?.get("size")?.jsonPrimitive?.longOrNull
                    val timeMs = data?.get("time")?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }
                    val md5 = data?.get("md5")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    val freeTrialInfo = data?.get("freeTrialInfo")
                    val isTrial = freeTrialInfo != null && freeTrialInfo !is JsonNull

                    if (url != null) {
                        val resolved = ResolvedSongUrl(
                            url = url,
                            gain = gain,
                            peak = peak,
                            bitrate = bitrateKbps,
                            sampleRate = sr,
                            formatType = type,
                            level = level,
                            size = size,
                            md5 = md5,
                            isFreeTrial = isTrial,
                            durationMs = timeMs,
                            bitrateBps = br?.takeIf { it > 0 }
                        )
                        if (isTrial) {
                            AppLogger.w("[AME_ONLINE_PLAY]", "--- Direct level ${q.value} returned trial audio snippet, trying lower level for full track...")
                            if (trialFallbackUrl == null) trialFallbackUrl = resolved
                        } else {
                            AppLogger.i("[AME_ONLINE_PLAY]", ">>> [SUCCESS] Direct resolved URL for '${song.title}' with level=$level (cost=${cost}ms, br=$br, sr=$sr, type=$type, size=$size, gain=$gain, peak=$peak, md5=$md5): $url")
                            return enrichWithQualityVdIfNeeded(song.id, resolved)
                        }
                    }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    AppLogger.d("[AME_ONLINE_PLAY]", "--- Direct quality level ${q.value} try failed: ${e.message}")
                }
            }
        }

        for (q in qualitiesToTry) {
            try {
                val startTime = System.currentTimeMillis()
                val response = client.get("$baseUrl/song/url/v1") {
                    parameter("id", song.id)
                    parameter("level", q.value)
                    if (q == QualityLevel.SKY) {
                        parameter("immerseType", "c51")
                    }
                }
                val cost = System.currentTimeMillis() - startTime
                val body = response.bodyAsText()

                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val data = json?.get("data")?.jsonArray?.firstOrNull()?.asJsonObjectOrNull
                val url = data?.get("url")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val gain = data?.get("gain")?.jsonPrimitive?.doubleOrNull?.toFloat()
                val peak = data?.get("peak")?.jsonPrimitive?.doubleOrNull?.toFloat()
                val br = data?.get("br")?.jsonPrimitive?.intOrNull
                val bitrateKbps = if (br != null && br > 0) br / 1000 else null
                val sr = data?.get("sr")?.jsonPrimitive?.intOrNull
                val type = data?.get("type")?.jsonPrimitive?.contentOrNull
                val level = data?.get("level")?.jsonPrimitive?.contentOrNull ?: q.value
                val size = data?.get("size")?.jsonPrimitive?.longOrNull
                val timeMs = data?.get("time")?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }
                val md5 = data?.get("md5")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val freeTrialInfo = data?.get("freeTrialInfo")
                val isTrial = freeTrialInfo != null && freeTrialInfo !is JsonNull

                if (url != null) {
                    val resolved = ResolvedSongUrl(
                        url = url,
                        gain = gain,
                        peak = peak,
                        bitrate = bitrateKbps,
                        sampleRate = sr,
                        formatType = type,
                        level = level,
                        size = size,
                        md5 = md5,
                        isFreeTrial = isTrial,
                        durationMs = timeMs,
                        bitrateBps = br?.takeIf { it > 0 }
                    )
                    if (isTrial) {
                        AppLogger.w("[AME_ONLINE_PLAY]", "--- API level ${q.value} returned trial audio snippet, trying lower level for full track...")
                        if (trialFallbackUrl == null) trialFallbackUrl = resolved
                    } else {
                        AppLogger.i("[AME_ONLINE_PLAY]", ">>> [SUCCESS] Successfully resolved URL for '${song.title}' with level=$level (cost=${cost}ms, br=$br, sr=$sr, type=$type, size=$size, gain=$gain, peak=$peak, md5=$md5): $url")
                        return enrichWithQualityVdIfNeeded(song.id, resolved)
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.d("[AME_ONLINE_PLAY]", "--- Quality level ${q.value} try failed: ${e.message}")
            }
        }

        // 若只获取到了试听片段且别无选择，使用试听片段作为兜底
        if (trialFallbackUrl != null) {
            AppLogger.w("[AME_ONLINE_PLAY]", ">>> Only trial audio snippet available for '${song.title}', returning snippet.")
            return trialFallbackUrl
        }

        // 兜底退回旧接口 /song/url
        AppLogger.w("[AME_ONLINE_PLAY]", "--- Trying legacy fallback for '${song.title}' (id=${song.id}) ---")
        val fallbackBitrates = listOf(320000, 128000)
        for (br in fallbackBitrates) {
            val fallbackDetails = getForcedMp3Details(song.id, br)
            if (fallbackDetails != null) return fallbackDetails
        }

        AppLogger.e("[AME_ONLINE_PLAY]", ">>> All song URL resolution attempts failed for '${song.title}' (id=${song.id})")
        return null
    }

    /**
     * 获取歌曲播放链接
     */
    suspend fun getSongUrl(
        song: PlayableMedia.Online,
        quality: QualityLevel? = null
    ): String? {
        return getSongUrlDetails(song, quality)?.url
    }

    private suspend fun getForcedMp3Details(songId: String, bitrate: Int): ResolvedSongUrl? {
        return try {
            val response = client.get("$baseUrl/song/url") {
                parameter("id", songId)
                parameter("br", bitrate)
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            val data = json?.get("data")?.jsonArray?.firstOrNull()?.asJsonObjectOrNull
            val url = data?.get("url")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
            val br = data.get("br")?.jsonPrimitive?.intOrNull ?: bitrate
            val size = data.get("size")?.jsonPrimitive?.longOrNull
            val timeMs = data.get("time")?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }
            val type = data.get("type")?.jsonPrimitive?.contentOrNull ?: "mp3"
            val gain = data.get("gain")?.jsonPrimitive?.doubleOrNull?.toFloat()
            val peak = data.get("peak")?.jsonPrimitive?.doubleOrNull?.toFloat()
            val md5 = data.get("md5")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val freeTrialInfo = data.get("freeTrialInfo")
            val isTrial = freeTrialInfo != null && freeTrialInfo !is JsonNull
            val resolved = ResolvedSongUrl(
                url = url,
                gain = gain,
                peak = peak,
                bitrate = br / 1000,
                sampleRate = 44100,
                formatType = type,
                level = if (br >= 320000) "exhigh" else "standard",
                size = size,
                md5 = md5,
                isFreeTrial = isTrial,
                durationMs = timeMs,
                bitrateBps = br.takeIf { it > 0 }
            )
            if (isTrial) resolved else enrichWithQualityVdIfNeeded(songId, resolved)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Tier 1 补全：当 /song/url/v1 返回的 gain 缺失或落入无效占位区间 (|gain| <= 0.001) 时，
     * 联合查询 /song/music/detail (l/m/h/sq/hr/je/jm/sk/db.vd) 与 /song/detail (l/m/h/sq/hr.vd) 补齐分音质 vd。
     */
    private suspend fun enrichWithQualityVdIfNeeded(songId: String, resolved: ResolvedSongUrl): ResolvedSongUrl {
        if (resolved.isFreeTrial) return resolved
        if (isValidNeteaseGainOrVd(resolved.gain?.toDouble())) return resolved
        val vdDb = withTimeoutOrNull(1800L) {
            getSongQualityVd(songId, resolved.level)
        }
        return if (vdDb != null) resolved.copy(vdDb = vdDb) else resolved
    }

    /**
     * 联合查询 /song/music/detail 与 /v3/song/detail 获取指定音质档位的规范化 Volume Delta (dB, -14.0 LUFS 基准)
     */
    suspend fun getSongQualityVd(songId: String, qualityLevel: String?): Float? {
        val idLong = songId.toLongOrNull() ?: return null
        val qLower = qualityLevel?.lowercase()
        val needsHighSpecEndpoint = qLower in setOf("jymaster", "jyeffect", "vivid", "sky", "dolby")

        // 0. 优先尝试从已加载的歌曲详情缓存零延迟命中基础档位 vd (l/m/h/sq/hr)
        if (!needsHighSpecEndpoint) {
            songDetailVdCache[songId]?.let { cachedMap ->
                extractQualityVdFromRawMap(cachedMap, qualityLevel)?.let { return it }
            }
        }

        // 1. 优先查询歌曲音质详情 (/song/music/detail，覆盖 l/m/h/sq/hr/je/jm/sk/db 高规格档位)
        if (isDirectMode) {
            try {
                val payload = buildJsonObject { put("songId", idLong) }.toString()
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_SONG_MUSIC_DETAIL,
                    NeteaseEndpoints.PATH_EAPI_SONG_MUSIC_DETAIL,
                    payload
                )
                val vd = extractQualityVdFromMusicDetailJson(body, qualityLevel)
                if (vd != null) return vd
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.d("AME_LOUDNESS", "Direct /song/music/detail vd fetch failed for $songId: ${e.message}")
            }
        } else {
            try {
                val resp = client.get("$baseUrl/song/music/detail") {
                    parameter("id", songId)
                }
                val vd = extractQualityVdFromMusicDetailJson(resp.bodyAsText(), qualityLevel)
                if (vd != null) return vd
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.d("AME_LOUDNESS", "Proxy /song/music/detail vd fetch failed for $songId: ${e.message}")
            }
        }

        // 若高规格接口未命中，再检查本地详情缓存兜底
        songDetailVdCache[songId]?.let { cachedMap ->
            extractQualityVdFromRawMap(cachedMap, qualityLevel)?.let { return it }
        }

        // 2. 回退查询歌曲基础详情 (/v3/song/detail，覆盖 l/m/h/sq/hr)
        if (isDirectMode) {
            try {
                val cArray = buildJsonArray { add(buildJsonObject { put("id", idLong) }) }.toString()
                val payload = buildJsonObject { put("c", cArray) }.toString()
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_SONG_DETAIL,
                    NeteaseEndpoints.PATH_EAPI_SONG_DETAIL,
                    payload
                )
                val vd = extractQualityVdFromSongDetailJson(body, qualityLevel)
                if (vd != null) return vd
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.d("AME_LOUDNESS", "Direct /song/detail vd fetch failed for $songId: ${e.message}")
            }
        } else {
            try {
                val resp = client.get("$baseUrl/song/detail") {
                    parameter("ids", songId)
                }
                val vd = extractQualityVdFromSongDetailJson(resp.bodyAsText(), qualityLevel)
                if (vd != null) return vd
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.d("AME_LOUDNESS", "Proxy /song/detail vd fetch failed for $songId: ${e.message}")
            }
        }

        return null
    }

    /**
     * 向云端请求指定歌曲所有实际可用的音质档位及其文件大小/采样率/比特率信息。
     * 优先查询 `/song/music/detail`（覆盖 l/m/h/sq/hr/je/db/sk/jm 全部高规格档位），
     * 失败或为空时回退 `/v3/song/detail`（覆盖基础档位 l/m/h/sq/hr）。
     */
    suspend fun getAvailableSongQualities(songId: String): List<AvailableSongQuality> = withContext(Dispatchers.IO) {
        val idLong = songId.toLongOrNull() ?: return@withContext emptyList()

        // 1. 优先查询 /song/music/detail
        if (isDirectMode) {
            try {
                val payload = buildJsonObject { put("songId", idLong) }.toString()
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_SONG_MUSIC_DETAIL,
                    NeteaseEndpoints.PATH_EAPI_SONG_MUSIC_DETAIL,
                    payload
                )
                val parsed = parseAvailableQualitiesFromMusicDetailJson(body)
                if (parsed.isNotEmpty()) {
                    AppLogger.i("AME_DOWNLOAD", "Direct /song/music/detail qualities for $songId: ${parsed.map { it.quality.value }}")
                    return@withContext parsed
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_DOWNLOAD", "Direct /song/music/detail failed for $songId: ${e.message}")
            }
        } else {
            try {
                val resp = client.get("$baseUrl/song/music/detail") {
                    parameter("id", songId)
                }
                val parsed = parseAvailableQualitiesFromMusicDetailJson(resp.bodyAsText())
                if (parsed.isNotEmpty()) {
                    AppLogger.i("AME_DOWNLOAD", "Proxy /song/music/detail qualities for $songId: ${parsed.map { it.quality.value }}")
                    return@withContext parsed
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_DOWNLOAD", "Proxy /song/music/detail failed for $songId: ${e.message}")
            }
        }

        // 2. 回退查询 /v3/song/detail
        if (isDirectMode) {
            try {
                val cArray = buildJsonArray { add(buildJsonObject { put("id", idLong) }) }.toString()
                val payload = buildJsonObject { put("c", cArray) }.toString()
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_SONG_DETAIL,
                    NeteaseEndpoints.PATH_EAPI_SONG_DETAIL,
                    payload
                )
                val parsed = parseAvailableQualitiesFromSongDetailJson(body)
                if (parsed.isNotEmpty()) return@withContext parsed
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_DOWNLOAD", "Direct /song/detail quality fallback failed for $songId: ${e.message}")
            }
        } else {
            try {
                val resp = client.get("$baseUrl/song/detail") {
                    parameter("ids", songId)
                }
                val parsed = parseAvailableQualitiesFromSongDetailJson(resp.bodyAsText())
                if (parsed.isNotEmpty()) return@withContext parsed
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_DOWNLOAD", "Proxy /song/detail quality fallback failed for $songId: ${e.message}")
            }
        }

        return@withContext emptyList()
    }

    companion object {
        const val MIN_VALID_GAIN_OR_VD_DB = 0.001
        const val NETEASE_GAIN_REFERENCE_LUFS = -18.0f     // 实测 /song/url/v1 gain 及 je/jm/db.vd 基准 (-18.0 LUFS)
        const val NETEASE_VD_REFERENCE_LUFS = -14.0f       // 实测 l/m/h/sq/hr/sk.vd 基准 (-14.0 LUFS)

        private val SCALED_1E4_VD_FIELDS = setOf("l", "m", "h", "sq", "hr")
        private val REF_MINUS_18_VD_FIELDS = setOf("je", "jm", "db", "vi")

        /**
         * 校验网易云返回的 gain / vd 是否有效（剔除 null、NaN、0、-0.0、-2.0E-4 等 |v| <= 0.001 占位值）
         */
        fun isValidNeteaseGainOrVd(rawValue: Double?): Boolean {
            if (rawValue == null || rawValue.isNaN() || rawValue.isInfinite()) return false
            return kotlin.math.abs(rawValue) > MIN_VALID_GAIN_OR_VD_DB
        }

        /**
         * 校准网易云接口 vd（Volume Delta）字段至规范化 dB 标度（统一换算到 -14.0 LUFS 基准）：
         * 实测验证结果（rN Frums - ハテ -8.7/-8.3 LUFS, The truth that you leave -11.6 LUFS, Clair De Lune -22.6 LUFS）：
         * - 基础音质字段 (l/m/h/sq/hr)：网易云官方返回 1e-4 dB 缩放整型（如 -56512.0 = -5.6512 dB，+86800.0 = +8.6800 dB），
         *   基准响度为 -14.0 LUFS（integratedLufs = -14.0 - vd/10000）；兼容代理/测试传入的浮点 dB 小数（如 -4.15）。
         * - 高规格字段 (je/jm/db/vi)：网易云返回直接浮点 dB（如 jm.vd = -9.6721），基准响度为 -18.0 LUFS，
         *   统一折算为 -14.0 LUFS 基准（vdDbRef14 = rawDb + 4.0）以消除与基础档位之间的 4.0 dB 基准差。
         * - 沉浸环绕声字段 (sk)：返回直接浮点 dB，基准响度为 -14.0 LUFS。
         * - 严格过滤绝对值 <= 0.001 dB 的未扫描占位值（含 0 / -0.0 / -2.0E-4 / 整型 -2.0 等）。
         */
        fun normalizeNeteaseVdToDb(rawVd: Double?, field: String? = null): Float? {
            if (rawVd == null || rawVd.isNaN() || rawVd.isInfinite()) return null
            val fieldLower = field?.lowercase()
            val isScaledField = fieldLower == null || fieldLower in SCALED_1E4_VD_FIELDS
            val isPureInteger = rawVd == kotlin.math.floor(rawVd)

            val rawDb = when {
                kotlin.math.abs(rawVd) > 35.0 && kotlin.math.abs(rawVd) <= 350_000.0 -> rawVd / 10_000.0
                kotlin.math.abs(rawVd) <= 35.0 -> {
                    // 对 l/m/h/sq/hr 字段，网易云官方永远返回 1e-4 dB 整型（如 -2.0 代表 -0.0002 dB 占位值）；
                    // 仅保留非整型浮点 dB（兼容代理/已转换数据），整型小值按 1e-4 dB 缩放到 dB 后再做 > 0.001 过滤。
                    if (fieldLower != null && isScaledField && isPureInteger) {
                        rawVd / 10_000.0
                    } else {
                        rawVd
                    }
                }
                else -> return null
            }

            if (kotlin.math.abs(rawDb) <= MIN_VALID_GAIN_OR_VD_DB) return null

            // 将 -18.0 LUFS 基准的 je/jm/db/vi 统一折算为 -14.0 LUFS 基准（-14 - (rawDb + 4) == -18 - rawDb）
            val ref14Db = if (fieldLower != null && fieldLower in REF_MINUS_18_VD_FIELDS) {
                rawDb + (NETEASE_VD_REFERENCE_LUFS - NETEASE_GAIN_REFERENCE_LUFS).toDouble()
            } else {
                rawDb
            }
            if (ref14Db < -30.0 || ref14Db > 24.0) return null
            return ref14Db.toFloat()
        }

        /**
         * 直接将指定音质档位的原始 vd 校准为真实综合响度 (LUFS)
         */
        fun calibrateNeteaseVdToLufs(rawVd: Double?, field: String? = null): Float? {
            val ref14Db = normalizeNeteaseVdToDb(rawVd, field) ?: return null
            return (NETEASE_VD_REFERENCE_LUFS - ref14Db).coerceIn(-70.0f, 0.0f)
        }

        /**
         * 根据当前播放音质档位构造优先查找的 JSON 音质字段顺序
         */
        internal fun qualityFieldSearchOrder(qualityLevel: String?): List<String> {
            val primary = when (qualityLevel?.lowercase()) {
                "jymaster" -> listOf("jm", "je", "hr", "sq", "h", "m", "l")
                "jyeffect" -> listOf("je", "hr", "sq", "h", "m", "l")
                "vivid" -> listOf("vi", "sk", "je", "hr", "sq", "h", "m", "l")
                "sky" -> listOf("sk", "je", "hr", "sq", "h", "m", "l")
                "dolby" -> listOf("db", "vi", "sk", "je", "hr", "sq", "h", "m", "l")
                "hires" -> listOf("hr", "sq", "h", "m", "l")
                "lossless" -> listOf("sq", "hr", "h", "m", "l")
                "exhigh" -> listOf("h", "sq", "m", "l")
                "higher" -> listOf("m", "h", "l", "sq")
                "standard" -> listOf("l", "m", "h", "sq")
                else -> listOf("hr", "sq", "h", "m", "l", "je", "jm", "vi", "sk", "db")
            }
            val all = listOf("jm", "je", "db", "vi", "sk", "hr", "sq", "h", "m", "l")
            return (primary + all).distinct()
        }

        /**
         * 计算指定音质的向下回退顺序：
         * - 普通音质链路：超清母带 (JYMASTER) > 高清臻音 (JYEFFECT) > Hi-Res (HIRES) > 无损 (LOSSLESS) > 极高 (EXHIGH) > 标准 (STANDARD)
         * - 特殊音质链路：杜比全景音 (DOLBY) > 臻音全景音 (VIVID) > 沉浸环绕音 (SKY)，
         *   之后按用户设定的 [specialFallbackTarget]（高清臻音 / Hi-Res / 无损）接入普通链路继续向下回退。
         */
        internal fun qualityFallbackOrder(
            targetQuality: QualityLevel,
            specialFallbackTarget: QualityLevel = QualityLevel.DEFAULT_SPECIAL_FALLBACK
        ): List<QualityLevel> {
            if (targetQuality.isSpecial) {
                val specialStartIdx = QualityLevel.SPECIAL_CHAIN.indexOf(targetQuality).coerceAtLeast(0)
                val specialPart = QualityLevel.SPECIAL_CHAIN.drop(specialStartIdx)
                val effectiveNormalStart = if (specialFallbackTarget in QualityLevel.SPECIAL_FALLBACK_OPTIONS) {
                    specialFallbackTarget
                } else {
                    QualityLevel.DEFAULT_SPECIAL_FALLBACK
                }
                val normalStartIdx = QualityLevel.NORMAL_CHAIN.indexOf(effectiveNormalStart).coerceAtLeast(0)
                val normalPart = QualityLevel.NORMAL_CHAIN.drop(normalStartIdx)
                return specialPart + normalPart
            }
            val normalIdx = QualityLevel.NORMAL_CHAIN.indexOf(targetQuality)
            return if (normalIdx >= 0) {
                QualityLevel.NORMAL_CHAIN.drop(normalIdx)
            } else {
                listOf(targetQuality)
            }
        }

        private const val REDPLUS_SVIP_VIP_CODE = 300

        /**
         * 解析网易云 `/api/music-vip-membership/client/vip/info`（及 `/vip/info/v2`）权益结果。
         *
         * 依据网易云官方 `UserPrivilege.isRedPlus()` 判定口径：
         * - 仅当 `redplus.vipCode == 300`（100=黑胶VIP, 220/230=音乐包, 300=黑胶SVIP）
         * - 且 `redplus.expireTime > effectiveNowMs`（优先采用服务端 `data.now`，避免本地时钟偏移）
         * - 且若存在 `redplus.vipLevel` 则必须 `> 0`
         * - 且若存在 `redplus.rights` 则必须不为 `false`
         * 时才判定为有效 SVIP，避免普通黑胶 VIP（如学生套餐、体验权益或历史残留字段）被误判为 SVIP。
         */
        internal fun parseVipEntitlement(
            json: JsonObject,
            nowMs: Long = System.currentTimeMillis(),
            expectedUserId: Long = 0L
        ): Pair<Boolean, Int> {
            val code = json["code"]?.jsonPrimitive?.intOrNull
            if (code != null && code != 200) {
                AppLogger.w("AME_LOGIN_DEBUG", "parseVipEntitlement: non-200 code=$code")
                return false to 0
            }
            val data = json["data"]?.asJsonObjectOrNull ?: json
            val responseUserId = data["userId"]?.jsonPrimitive?.longOrNull
            if (expectedUserId > 0L && responseUserId != null && responseUserId > 0L && responseUserId != expectedUserId) {
                AppLogger.w(
                    "AME_LOGIN_DEBUG",
                    "parseVipEntitlement: userId mismatch expected=$expectedUserId actual=$responseUserId"
                )
                return false to 0
            }
            val serverNowMs = data["now"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }
            val effectiveNowMs = serverNowMs ?: nowMs
            val vipRights = data["vipRights"]?.asJsonObjectOrNull
            val redplus = data["redplus"]?.asJsonObjectOrNull ?: vipRights?.get("redplus")?.asJsonObjectOrNull
            val associator = data["associator"]?.asJsonObjectOrNull ?: vipRights?.get("associator")?.asJsonObjectOrNull

            val redplusVipCode = redplus?.get("vipCode")?.jsonPrimitive?.intOrNull ?: 0
            val redplusExpireTime = redplus?.get("expireTime")?.jsonPrimitive?.longOrNull ?: 0L
            val redplusVipLevel = redplus?.get("vipLevel")?.jsonPrimitive?.intOrNull
            val redplusRights = redplus?.get("rights")?.jsonPrimitive?.booleanOrNull

            val hasValidVipLevel = redplusVipLevel == null || redplusVipLevel > 0
            val hasValidRights = redplusRights != false
            val redplusActive = redplus != null &&
                redplusVipCode == REDPLUS_SVIP_VIP_CODE &&
                redplusExpireTime > effectiveNowMs &&
                hasValidVipLevel &&
                hasValidRights

            val redVipLevel = data["redVipLevel"]?.jsonPrimitive?.intOrNull
                ?: vipRights?.get("redVipLevel")?.jsonPrimitive?.intOrNull
                ?: associator?.get("vipLevel")?.jsonPrimitive?.intOrNull
                ?: 0
            AppLogger.i(
                "AME_LOGIN_DEBUG",
                "parseVipEntitlement: isSvip=$redplusActive, vipCode=$redplusVipCode, vipLevel=$redplusVipLevel, rights=$redplusRights, redplusExpire=$redplusExpireTime, now=$effectiveNowMs, redVipLevel=$redVipLevel, redplus=$redplus"
            )
            return redplusActive to redVipLevel
        }

        internal fun extractQualityVdFromMusicDetailJson(body: String, qualityLevel: String?): Float? {
            return try {
                val root = Json.parseToJsonElement(body).asJsonObjectOrNull ?: return null
                val dataObj = root["data"]?.asJsonObjectOrNull ?: root
                extractQualityVdFromObject(dataObj, qualityLevel)
            } catch (_: Exception) {
                null
            }
        }

        internal fun extractQualityVdFromSongDetailJson(body: String, qualityLevel: String?): Float? {
            return try {
                val root = Json.parseToJsonElement(body).asJsonObjectOrNull ?: return null
                val firstSong = root["songs"]?.jsonArray?.firstOrNull()?.asJsonObjectOrNull ?: return null
                extractQualityVdFromObject(firstSong, qualityLevel)
            } catch (_: Exception) {
                null
            }
        }

        private fun extractQualityVdFromObject(container: JsonObject, qualityLevel: String?): Float? {
            for (field in qualityFieldSearchOrder(qualityLevel)) {
                val qualityObj = container[field]?.asJsonObjectOrNull ?: continue
                val rawVd = qualityObj["vd"]?.jsonPrimitive?.doubleOrNull
                val normalized = normalizeNeteaseVdToDb(rawVd, field)
                if (normalized != null) return normalized
            }
            return null
        }

        private fun extractQualityVdFromRawMap(rawVds: Map<String, Double>, qualityLevel: String?): Float? {
            for (field in qualityFieldSearchOrder(qualityLevel)) {
                val rawVd = rawVds[field] ?: continue
                val normalized = normalizeNeteaseVdToDb(rawVd, field)
                if (normalized != null) return normalized
            }
            return null
        }

        internal fun parseAvailableQualitiesFromMusicDetailJson(body: String): List<AvailableSongQuality> {
            return try {
                val root = Json.parseToJsonElement(body).asJsonObjectOrNull ?: return emptyList()
                val dataObj = root["data"]?.asJsonObjectOrNull ?: root
                extractAvailableQualitiesFromObject(dataObj)
            } catch (_: Exception) {
                emptyList()
            }
        }

        internal fun parseAvailableQualitiesFromSongDetailJson(body: String): List<AvailableSongQuality> {
            return try {
                val root = Json.parseToJsonElement(body).asJsonObjectOrNull ?: return emptyList()
                val firstSong = root["songs"]?.jsonArray?.firstOrNull()?.asJsonObjectOrNull ?: return emptyList()
                extractAvailableQualitiesFromObject(firstSong)
            } catch (_: Exception) {
                emptyList()
            }
        }

        private fun extractAvailableQualitiesFromObject(container: JsonObject): List<AvailableSongQuality> {
            val fieldToQuality = listOf(
                "db" to QualityLevel.DOLBY,
                "vi" to QualityLevel.VIVID,
                "sk" to QualityLevel.SKY,
                "jm" to QualityLevel.JYMASTER,
                "je" to QualityLevel.JYEFFECT,
                "hr" to QualityLevel.HIRES,
                "sq" to QualityLevel.LOSSLESS,
                "h" to QualityLevel.EXHIGH,
                "l" to QualityLevel.STANDARD
            )
            val result = mutableListOf<AvailableSongQuality>()
            for ((field, qualityLevel) in fieldToQuality) {
                val obj = container[field]?.asJsonObjectOrNull
                    ?: if (field == "l") container["m"]?.asJsonObjectOrNull else null
                if (obj == null) continue
                val br = obj["br"]?.jsonPrimitive?.intOrNull ?: 0
                val sr = obj["sr"]?.jsonPrimitive?.intOrNull ?: 0
                val size = obj["size"]?.jsonPrimitive?.longOrNull ?: 0L
                if (size > 0L || br > 0 || sr > 0) {
                    result.add(
                        AvailableSongQuality(
                            quality = qualityLevel,
                            bitrateBps = br,
                            sampleRateHz = sr,
                            fileSizeBytes = size
                        )
                    )
                }
            }
            return result
        }

        internal fun parseUserProfileFromResponses(
            accountJson: JsonObject?,
            detailJson: JsonObject?,
            statusJson: JsonObject? = null,
            isSvip: Boolean = false,
            redVipLevel: Int = 0
        ): UserProfile? {
            val accountProfile = accountJson?.get("profile")?.asJsonObjectOrNull
                ?: accountJson?.get("data")?.asJsonObjectOrNull?.get("profile")?.asJsonObjectOrNull
            val accountObj = accountJson?.get("account")?.asJsonObjectOrNull
                ?: accountJson?.get("data")?.asJsonObjectOrNull?.get("account")?.asJsonObjectOrNull
            val detailProfile = detailJson?.get("profile")?.asJsonObjectOrNull
            val statusProfile = statusJson?.get("data")?.asJsonObjectOrNull?.get("profile")?.asJsonObjectOrNull
                ?: statusJson?.get("profile")?.asJsonObjectOrNull

            fun firstNonBlankString(key: String): String {
                val candidates = listOf(detailProfile, accountProfile, statusProfile, accountObj)
                for (obj in candidates) {
                    val value = obj?.get(key)?.jsonPrimitive?.contentOrNull
                    if (!value.isNullOrBlank()) return value
                }
                return ""
            }

            fun firstStringOrNull(key: String): String? {
                val candidates = listOf(detailProfile, accountProfile, statusProfile, accountObj)
                for (obj in candidates) {
                    val el = obj?.get(key)
                    if (el != null && el !is JsonNull) {
                        val value = el.jsonPrimitive.contentOrNull
                        if (value != null) return value
                    }
                }
                return null
            }

            fun firstInt(key: String, default: Int = 0): Int {
                val candidates = listOf(detailProfile, accountProfile, statusProfile, accountObj)
                for (obj in candidates) {
                    val value = obj?.get(key)?.jsonPrimitive?.intOrNull
                    if (value != null) return value
                }
                return default
            }

            fun firstLong(key: String, default: Long = 0L): Long {
                val candidates = listOf(detailProfile, accountProfile, statusProfile, accountObj)
                for (obj in candidates) {
                    val value = obj?.get(key)?.jsonPrimitive?.longOrNull
                    if (value != null) return value
                }
                return default
            }

            val userId = detailProfile?.get("userId")?.jsonPrimitive?.longOrNull
                ?: accountProfile?.get("userId")?.jsonPrimitive?.longOrNull
                ?: accountObj?.get("id")?.jsonPrimitive?.longOrNull
                ?: statusProfile?.get("userId")?.jsonPrimitive?.longOrNull
                ?: detailProfile?.get("id")?.jsonPrimitive?.longOrNull
                ?: accountProfile?.get("id")?.jsonPrimitive?.longOrNull
                ?: 0L

            val rawNickname = firstNonBlankString("nickname")
                .ifBlank { firstNonBlankString("userName") }

            if (rawNickname.isBlank() && userId <= 0L) return null

            val avatarUrl = firstNonBlankString("avatarUrl")
            val backgroundUrl = firstNonBlankString("backgroundUrl")
            val vipType = firstInt("vipType", 0)
            val signature = firstStringOrNull("signature") ?: ""
            val gender = UserProfileValidator.normalizeGender(firstInt("gender", UserProfile.GENDER_SECRET))
            val birthday = firstLong("birthday", 0L)
            val province = firstInt("province", 0)
            val city = firstInt("city", 0)
            val level = detailJson?.get("level")?.jsonPrimitive?.intOrNull ?: 0
            val listenSongs = detailJson?.get("listenSongs")?.jsonPrimitive?.intOrNull ?: 0
            val follows = firstInt("follows", 0)
            val followeds = firstInt("followeds", 0)
            val createDays = detailJson?.get("createDays")?.jsonPrimitive?.intOrNull ?: 0

            return UserProfile(
                userId = userId,
                nickname = rawNickname.ifBlank { "网易云用户$userId" },
                avatarUrl = avatarUrl,
                vipType = vipType,
                signature = signature,
                isSvip = isSvip,
                redVipLevel = redVipLevel,
                gender = gender,
                birthday = birthday,
                province = province,
                city = city,
                level = level,
                listenSongs = listenSongs,
                follows = follows,
                followeds = followeds,
                createDays = createDays,
                backgroundUrl = backgroundUrl
            )
        }

        internal fun parseNosTokenAllocResponse(body: String): Triple<String, String, String>? {
            return try {
                val root = Json.parseToJsonElement(body).asJsonObjectOrNull ?: return null
                val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
                if (code != 200) return null
                val result = root["result"]?.asJsonObjectOrNull ?: return null
                val token = result["token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
                val objectKey = result["objectKey"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
                val docId = result["docId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
                Triple(token, objectKey, docId)
            } catch (_: Exception) {
                null
            }
        }

        internal fun extractApiErrorMessage(json: JsonObject?, defaultMessage: String): String {
            if (json == null) return defaultMessage
            val directMsg = json["message"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: json["msg"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: json["data"]?.asJsonObjectOrNull?.get("message")?.jsonPrimitive?.contentOrNull?.trim()
                ?: json["data"]?.asJsonObjectOrNull?.get("msg")?.jsonPrimitive?.contentOrNull?.trim()
            if (!directMsg.isNullOrBlank()) return directMsg
            val code = json["code"]?.jsonPrimitive?.intOrNull
            return when (code) {
                301 -> "登录状态已失效，请重新登录网易云账号"
                400 -> "提交的个人资料参数不符合网易云要求"
                405 -> "操作过于频繁，请稍后再试"
                408 -> "昵称已被占用或请求超时，请更换后重试"
                null -> defaultMessage
                else -> "$defaultMessage (code=$code)"
            }
        }
    }

    data class NcmLyricData(
        val lrc: String? = null,
        val tlyric: String? = null,
        val yrc: String? = null,
        val romalrc: String? = null,
        val ytlrc: String? = null,
        val yromalrc: String? = null
    )

    suspend fun getLyric(songId: String): NcmLyricData? {
        if (isDirectMode) {
            try {
                val songIdLong = songId.toLongOrNull() ?: 0L
                val payload = buildJsonObject {
                    put("id", songIdLong)
                    put("cp", false)
                    put("tv", 0)
                    put("lv", 0)
                    put("rv", 0)
                    put("kv", 0)
                    put("yv", 0)
                    put("ytv", 0)
                    put("yrv", 0)
                }.toString()
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_SONG_LYRIC,
                    NeteaseEndpoints.PATH_EAPI_SONG_LYRIC,
                    payload
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val lrc = json?.get("lrc")?.asJsonObjectOrNull?.get("lyric")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val tlyric = json?.get("tlyric")?.asJsonObjectOrNull?.get("lyric")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val yrc = json?.get("yrc")?.asJsonObjectOrNull?.get("lyric")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val romalrc = json?.get("romalrc")?.asJsonObjectOrNull?.get("lyric")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val ytlrc = json?.get("ytlrc")?.asJsonObjectOrNull?.get("lyric")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val yromalrc = json?.get("yromalrc")?.asJsonObjectOrNull?.get("lyric")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                if (lrc != null || tlyric != null || yrc != null || romalrc != null || ytlrc != null || yromalrc != null) {
                    return NcmLyricData(lrc, tlyric, yrc, romalrc, ytlrc, yromalrc)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_NCM_API", "Direct getLyric failed: ${e.message}")
            }
        }
        return try {
            val response = client.get("$baseUrl/lyric") {
                parameter("id", songId)
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull ?: return null
            val lrc = json["lrc"]?.asJsonObjectOrNull?.get("lyric")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val tlyric = json["tlyric"]?.asJsonObjectOrNull?.get("lyric")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val yrc = json["yrc"]?.asJsonObjectOrNull?.get("lyric")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val romalrc = json["romalrc"]?.asJsonObjectOrNull?.get("lyric")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val ytlrc = json["ytlrc"]?.asJsonObjectOrNull?.get("lyric")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val yromalrc = json["yromalrc"]?.asJsonObjectOrNull?.get("lyric")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            if (lrc != null || tlyric != null || yrc != null || romalrc != null || ytlrc != null || yromalrc != null) {
                NcmLyricData(lrc, tlyric, yrc, romalrc, ytlrc, yromalrc)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    // ==========================================
    // 扫码登录 API 支持
    // ==========================================

    suspend fun getQrKey(): String? {
        if (isDirectMode) {
            try {
                val payload = buildJsonObject {
                    put("type", 1)
                    put("csrf_token", "")
                }.toString()
                val (body, _) = directClient.postWeapi(
                    client,
                    NeteaseEndpoints.URL_WEAPI_LOGIN_QR_KEY,
                    payload,
                    isQrLogin = true
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val key = json?.get("data")?.asJsonObjectOrNull?.get("unikey")?.jsonPrimitive?.contentOrNull
                    ?: json?.get("unikey")?.jsonPrimitive?.contentOrNull
                AppLogger.i("AME_QR_DEBUG", "Direct getQrKey result: $key")
                if (!key.isNullOrBlank()) return key
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.e("AME_QR_DEBUG", "Direct getQrKey failed", e)
            }
        }
        return try {
            val response = client.get("$baseUrl/login/qr/key") {
                parameter("timestamp", System.currentTimeMillis())
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            val key = json?.get("data")?.asJsonObjectOrNull?.get("unikey")?.jsonPrimitive?.contentOrNull
                ?: json?.get("unikey")?.jsonPrimitive?.contentOrNull
            AppLogger.i("AME_QR_DEBUG", "getQrKey result: $key")
            key?.takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_QR_DEBUG", "getQrKey failed", e)
            null
        }
    }

    suspend fun createQrUrl(key: String): Pair<String?, String?>? {
        if (isDirectMode) {
            val qrUrl = NeteaseEndpoints.QR_LOGIN_URL_PREFIX + key
            AppLogger.i("AME_QR_DEBUG", "Direct createQrUrl: qrurl=$qrUrl")
            return Pair(null, qrUrl)
        }
        return try {
            val response = client.get("$baseUrl/login/qr/create") {
                parameter("key", key)
                parameter("qrimg", true)
                parameter("timestamp", System.currentTimeMillis())
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            val dataObj = json?.get("data")?.asJsonObjectOrNull
            val qrimg = dataObj?.get("qrimg")?.jsonPrimitive?.contentOrNull
            val qrurl = dataObj?.get("qrurl")?.jsonPrimitive?.contentOrNull
            AppLogger.i("AME_QR_DEBUG", "createQrUrl result length: ${qrimg?.length ?: 0}, hasUrl: ${qrurl != null}")
            Pair(qrimg, qrurl)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_QR_DEBUG", "createQrUrl failed", e)
            null
        }
    }

    suspend fun checkQrStatus(key: String): QrCheckResult {
        if (isDirectMode) {
            try {
                val payload = buildJsonObject {
                    put("key", key)
                    put("type", 1)
                    put("csrf_token", "")
                }.toString()
                val (body, setCookies) = directClient.postWeapi(
                    client,
                    NeteaseEndpoints.URL_WEAPI_LOGIN_QR_CHECK,
                    payload,
                    isQrLogin = true
                )
                val json = try { Json.parseToJsonElement(body).asJsonObjectOrNull } catch (_: Exception) { null }
                val code = json?.get("code")?.jsonPrimitive?.intOrNull ?: 0
                val message = json?.get("message")?.jsonPrimitive?.contentOrNull ?: ""

                val status = when (code) {
                    800 -> QrStatus.EXPIRED
                    801 -> QrStatus.WAITING
                    802 -> QrStatus.SCANNING
                    803 -> {
                        var cookieStr = json?.get("cookie")?.jsonPrimitive?.contentOrNull ?: ""
                        if (cookieStr.isBlank() && setCookies.isNotEmpty()) {
                            cookieStr = setCookies.joinToString("; ")
                        }
                        val cleanedCookie = UserSessionManager.cleanCookieString(cookieStr)
                        AppLogger.i("AME_LOGIN_DEBUG", "803 Success! Extracted & Cleaned cookie: $cleanedCookie")
                        if (cleanedCookie.isNotBlank()) {
                            sessionManager?.saveCookie(cleanedCookie)
                            getUserProfile()
                        }
                        QrStatus.SUCCESS
                    }
                    else -> QrStatus.UNKNOWN
                }
                return QrCheckResult(status = status, message = message, cookie = sessionManager?.getCookie() ?: "")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.e("AME_LOGIN_DEBUG", "Direct checkQrStatus exception", e)
                return QrCheckResult(status = QrStatus.UNKNOWN, message = e.message ?: "Network error")
            }
        }
        return try {
            val response = client.get("$baseUrl/login/qr/check") {
                parameter("key", key)
                parameter("timestamp", System.currentTimeMillis())
            }
            val body = response.bodyAsText()
            val json = try { Json.parseToJsonElement(body).asJsonObjectOrNull } catch (_: Exception) { null }
            val code = json?.get("code")?.jsonPrimitive?.intOrNull ?: 0
            val message = json?.get("message")?.jsonPrimitive?.contentOrNull ?: ""

            val status = when (code) {
                800 -> QrStatus.EXPIRED
                801 -> QrStatus.WAITING
                802 -> QrStatus.SCANNING
                803 -> {
                    var cookieStr = json?.get("cookie")?.jsonPrimitive?.contentOrNull ?: ""
                    if (cookieStr.isBlank()) {
                        val setCookies = response.headers.getAll("Set-Cookie")
                        if (!setCookies.isNullOrEmpty()) {
                            cookieStr = setCookies.joinToString("; ")
                        }
                    }
                    val cleanedCookie = UserSessionManager.cleanCookieString(cookieStr)
                    AppLogger.i("AME_LOGIN_DEBUG", "803 Success! Extracted & Cleaned cookie: $cleanedCookie")
                    if (cleanedCookie.isNotBlank()) {
                        sessionManager?.saveCookie(cleanedCookie)
                        getUserProfile()
                    }
                    QrStatus.SUCCESS
                }
                else -> QrStatus.UNKNOWN
            }
            QrCheckResult(status = status, message = message, cookie = sessionManager?.getCookie() ?: "")
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_LOGIN_DEBUG", "checkQrStatus exception", e)
            QrCheckResult(status = QrStatus.UNKNOWN, message = e.message ?: "Network error")
        }
    }

    // ==========================================
    // 用户个人中心与歌单 API 支持
    // ==========================================

    private fun extractCsrfToken(): String {
        val rawCookie = sessionManager?.getCookie().orEmpty()
        val cleaned = UserSessionManager.cleanCookieString(rawCookie)
        return cleaned.split(";")
            .map { it.trim() }
            .firstOrNull { it.startsWith("__csrf=") }
            ?.substringAfter("__csrf=")
            ?.trim()
            .orEmpty()
    }

    private fun withCsrfQuery(url: String, csrf: String): String {
        if (csrf.isBlank()) return url
        val separator = if (url.contains("?")) "&" else "?"
        return "$url${separator}csrf_token=$csrf"
    }

    private suspend fun fetchDirectUserDetailJson(userId: Long): JsonObject? {
        if (userId <= 0L) return null
        val csrf = extractCsrfToken()
        // 1. Official WeAPI /weapi/v1/user/detail/{uid}
        try {
            val payload = buildJsonObject { put("csrf_token", csrf) }.toString()
            val (detailBody, _) = directClient.postWeapi(
                client,
                withCsrfQuery("${NeteaseEndpoints.URL_WEAPI_USER_DETAIL_PREFIX}$userId", csrf),
                payload
            )
            val parsed = Json.parseToJsonElement(detailBody).asJsonObjectOrNull
            if (parsed != null && parsed["profile"]?.asJsonObjectOrNull != null) {
                return parsed
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.d("AME_LOGIN_DEBUG", "Direct WeAPI /v1/user/detail/$userId failed: ${e.message}")
        }

        // 2. Fallback EAPI /eapi/v1/user/detail/{uid}
        try {
            val detailBody = directClient.postEapi(
                client,
                "${NeteaseEndpoints.URL_EAPI_USER_DETAIL}/$userId",
                "${NeteaseEndpoints.PATH_EAPI_USER_DETAIL}/$userId",
                "{}"
            )
            val parsed = Json.parseToJsonElement(detailBody).asJsonObjectOrNull
            if (parsed != null && parsed["profile"]?.asJsonObjectOrNull != null) {
                return parsed
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.d("AME_LOGIN_DEBUG", "Direct EAPI /v1/user/detail/$userId failed: ${e.message}")
        }

        // 3. Legacy EAPI fallback with userId in payload
        return try {
            val detailBody = directClient.postEapi(
                client,
                NeteaseEndpoints.URL_EAPI_USER_DETAIL,
                NeteaseEndpoints.PATH_EAPI_USER_DETAIL,
                """{"userId":$userId}"""
            )
            Json.parseToJsonElement(detailBody).asJsonObjectOrNull
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            null
        }
    }

    suspend fun getUserProfile(): UserProfile? {
        if (isDirectMode) {
            try {
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_USER_ACCOUNT,
                    NeteaseEndpoints.PATH_EAPI_USER_ACCOUNT,
                    "{}"
                )
                val rootObj = try { Json.parseToJsonElement(body).asJsonObjectOrNull } catch (_: Exception) { null }
                val preliminary = parseUserProfileFromResponses(accountJson = rootObj, detailJson = null)
                val userId = preliminary?.userId ?: 0L
                val detailJson = if (userId > 0L) fetchDirectUserDetailJson(userId) else null

                val combinedBase = parseUserProfileFromResponses(
                    accountJson = rootObj,
                    detailJson = detailJson
                )
                if (combinedBase != null) {
                    val (isSvip, redVipLevel) = fetchVipEntitlement(combinedBase.userId)
                    val profile = combinedBase.copy(
                        isSvip = isSvip,
                        redVipLevel = redVipLevel
                    )
                    AppLogger.i(
                        "AME_LOGIN_DEBUG",
                        "Direct getUserProfile success: userId=${profile.userId}, nickname=${profile.nickname}, level=${profile.level}, gender=${profile.gender}, listenSongs=${profile.listenSongs}, vipType=${profile.vipType}, isSvip=$isSvip, vipTier=${profile.vipTier}, redVipLevel=$redVipLevel"
                    )
                    sessionManager?.saveUserProfile(profile)
                    return profile
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_LOGIN_DEBUG", "Direct getUserProfile failed: ${e.message}")
            }
        }
        return try {
            val response = client.get("$baseUrl/user/account") {
                parameter("timestamp", System.currentTimeMillis())
            }
            val body = response.bodyAsText()
            AppLogger.i("AME_LOGIN_DEBUG", "/user/account body: $body")
            val rootObj = try { Json.parseToJsonElement(body).asJsonObjectOrNull } catch (_: Exception) { null }
            val preliminary = parseUserProfileFromResponses(accountJson = rootObj, detailJson = null)
            var userId = preliminary?.userId ?: 0L
            var detailJson: JsonObject? = null
            var statusRoot: JsonObject? = null

            if (userId > 0L) {
                try {
                    val detailResp = client.get("$baseUrl/user/detail") {
                        parameter("uid", userId)
                        parameter("timestamp", System.currentTimeMillis())
                    }
                    detailJson = Json.parseToJsonElement(detailResp.bodyAsText()).asJsonObjectOrNull
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    AppLogger.e("AME_LOGIN_DEBUG", "fetch /user/detail failed", e)
                }
            }

            val beforeStatus = parseUserProfileFromResponses(accountJson = rootObj, detailJson = detailJson)
            if (beforeStatus == null || beforeStatus.nickname.isBlank()) {
                try {
                    val statusResp = client.get("$baseUrl/login/status") {
                        parameter("timestamp", System.currentTimeMillis())
                    }
                    statusRoot = Json.parseToJsonElement(statusResp.bodyAsText()).asJsonObjectOrNull
                    val statusUid = parseUserProfileFromResponses(null, null, statusRoot)?.userId ?: 0L
                    if (userId <= 0L && statusUid > 0L) {
                        userId = statusUid
                        if (detailJson == null) {
                            runCatching {
                                val detailResp = client.get("$baseUrl/user/detail") {
                                    parameter("uid", userId)
                                    parameter("timestamp", System.currentTimeMillis())
                                }
                                detailJson = Json.parseToJsonElement(detailResp.bodyAsText()).asJsonObjectOrNull
                            }
                        }
                    }
                } catch (_: Exception) {}
            }

            val combinedBase = parseUserProfileFromResponses(
                accountJson = rootObj,
                detailJson = detailJson,
                statusJson = statusRoot
            )
            if (combinedBase != null) {
                val (isSvip, redVipLevel) = fetchVipEntitlement(combinedBase.userId)
                val profile = combinedBase.copy(
                    isSvip = isSvip,
                    redVipLevel = redVipLevel
                )
                AppLogger.i(
                    "AME_LOGIN_DEBUG",
                    "getUserProfile success: userId=${profile.userId}, nickname=${profile.nickname}, avatar=${profile.avatarUrl}, level=${profile.level}, gender=${profile.gender}, vipType=${profile.vipType}, isSvip=$isSvip, vipTier=${profile.vipTier}, redVipLevel=$redVipLevel"
                )
                sessionManager?.saveUserProfile(profile)
                return profile
            }
            null
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_LOGIN_DEBUG", "getUserProfile Exception", e)
            null
        }
    }

    /**
     * 更新网易云个人资料（昵称、个性签名、性别、生日、省市），并在 code == 200 后重新拉取
     * [getUserProfile] 确认变更已在云端生效并同步更新本地会话缓存。
     */
    suspend fun updateUserProfile(
        nickname: String,
        signature: String,
        gender: Int,
        birthday: Long = 0L,
        province: Int = 0,
        city: Int = 0
    ): Result<UserProfile> {
        if (sessionManager != null && !sessionManager.isLoggedIn()) {
            return Result.failure(IllegalStateException("请先登录网易云账号"))
        }

        val existingProfile = sessionManager?.getUserProfile()
        if (nickname.isBlank() || existingProfile?.nickname != nickname) {
            val validation = UserProfileValidator.validateNickname(nickname)
            if (!validation.isValid) {
                return Result.failure(IllegalArgumentException(validation.errorMessage ?: "昵称格式不符合要求"))
            }
        }

        val safeGender = UserProfileValidator.normalizeGender(gender)
        val effectiveBirthday = if (birthday != 0L) birthday else (existingProfile?.birthday ?: 0L)
        val effectiveProvince = if (province != 0) province else (existingProfile?.province ?: 0)
        val effectiveCity = if (city != 0) city else (existingProfile?.city ?: 0)

        return try {
            val responseJson: JsonObject? = if (isDirectMode) {
                val csrf = extractCsrfToken()
                val payload = buildJsonObject {
                    put("avatarImgId", "0")
                    put("birthday", effectiveBirthday)
                    put("city", effectiveCity)
                    put("gender", safeGender)
                    put("nickname", nickname)
                    put("province", effectiveProvince)
                    put("signature", signature)
                    put("csrf_token", csrf)
                }.toString()
                val (body, _) = directClient.postWeapi(
                    client,
                    withCsrfQuery(NeteaseEndpoints.URL_WEAPI_USER_PROFILE_UPDATE, csrf),
                    payload
                )
                AppLogger.i("AME_PROFILE_UPDATE", "Direct profile update response: $body")
                runCatching { Json.parseToJsonElement(body).asJsonObjectOrNull }.getOrNull()
            } else {
                val response = client.get("$baseUrl/user/update") {
                    parameter("gender", safeGender)
                    parameter("birthday", effectiveBirthday)
                    parameter("nickname", nickname)
                    parameter("province", effectiveProvince)
                    parameter("city", effectiveCity)
                    parameter("signature", signature)
                    parameter("timestamp", System.currentTimeMillis())
                }
                val body = response.bodyAsText()
                AppLogger.i("AME_PROFILE_UPDATE", "Proxy profile update response: $body")
                runCatching { Json.parseToJsonElement(body).asJsonObjectOrNull }.getOrNull()
            }

            val code = responseJson?.get("code")?.jsonPrimitive?.intOrNull ?: -1
            if (code != 200) {
                val errorMsg = extractApiErrorMessage(responseJson, "修改个人资料失败")
                AppLogger.w("AME_PROFILE_UPDATE", "updateUserProfile rejected: code=$code, msg=$errorMsg")
                return Result.failure(IllegalStateException(errorMsg))
            }

            // Re-fetch from NetEase to confirm the update took effect and refresh UserSessionManager
            val refreshed = getUserProfile() ?: run {
                delay(300L)
                getUserProfile()
            }
            if (refreshed != null) {
                Result.success(refreshed)
            } else {
                Result.failure(IllegalStateException("资料已提交，但刷新网易云资料确认失败，请稍后重试"))
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_PROFILE_UPDATE", "updateUserProfile failed", e)
            Result.failure(e)
        }
    }

    /**
     * 上传并绑定网易云用户头像：
     * - 直连模式：1) /weapi/nos/token/alloc 获取上传凭证；2) 上传 JPEG 至 NOS；3) /weapi/user/avatar/upload/v1 绑定；4) 重新拉取 [getUserProfile] 确认。
     * - 代理模式：Multipart 上传至 `$baseUrl/avatar/upload` 并重新拉取 [getUserProfile] 确认。
     */
    suspend fun uploadUserAvatar(
        imageBytes: ByteArray,
        fileName: String = "avatar.jpg"
    ): Result<String> {
        if (imageBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("头像图片数据为空"))
        }
        if (sessionManager != null && !sessionManager.isLoggedIn()) {
            return Result.failure(IllegalStateException("请先登录网易云账号"))
        }

        val safeFileName = fileName.ifBlank { "avatar.jpg" }
        return try {
            var directReturnedUrl: String? = null
            if (isDirectMode) {
                val csrf = extractCsrfToken()
                val ext = safeFileName.substringAfterLast('.', "jpg").lowercase().ifBlank { "jpg" }

                // Step 1: Allocate NOS upload token
                val allocPayload = buildJsonObject {
                    put("bucket", NeteaseEndpoints.NOS_AVATAR_BUCKET)
                    put("ext", ext)
                    put("filename", safeFileName)
                    put("local", false)
                    put("nos_product", 0)
                    put("type", "other")
                    put("csrf_token", csrf)
                }.toString()
                val (allocBody, _) = directClient.postWeapi(
                    client,
                    withCsrfQuery(NeteaseEndpoints.URL_WEAPI_NOS_TOKEN_ALLOC, csrf),
                    allocPayload
                )
                val allocJson = runCatching { Json.parseToJsonElement(allocBody).asJsonObjectOrNull }.getOrNull()
                val (nosToken, objectKey, docId) = parseNosTokenAllocResponse(allocBody)
                    ?: return Result.failure(
                        IllegalStateException(extractApiErrorMessage(allocJson, "获取头像上传凭证失败"))
                    )

                // Step 2: Upload bytes to NetEase NOS storage
                val primaryNosUrl =
                    "${NeteaseEndpoints.HOST_NOS_UPLOAD}/${NeteaseEndpoints.NOS_AVATAR_BUCKET}/$objectKey?offset=0&complete=true&version=1.0"
                var uploadResp = client.post(primaryNosUrl) {
                    header("x-nos-token", nosToken)
                    setBody(ByteArrayContent(imageBytes, ContentType.Image.JPEG))
                }
                if (!uploadResp.status.isSuccess() && objectKey.contains("/")) {
                    val encodedKey = objectKey.replace("/", "%2F")
                    val fallbackNosUrl =
                        "${NeteaseEndpoints.HOST_NOS_UPLOAD}/${NeteaseEndpoints.NOS_AVATAR_BUCKET}/$encodedKey?offset=0&complete=true&version=1.0"
                    uploadResp = client.post(fallbackNosUrl) {
                        header("x-nos-token", nosToken)
                        setBody(ByteArrayContent(imageBytes, ContentType.Image.JPEG))
                    }
                }
                if (!uploadResp.status.isSuccess()) {
                    val errBody = runCatching { uploadResp.bodyAsText() }.getOrDefault("")
                    AppLogger.w("AME_PROFILE_UPDATE", "NOS upload failed HTTP ${uploadResp.status.value}: $errBody")
                    return Result.failure(
                        IllegalStateException("头像上传至网易云存储失败 (HTTP ${uploadResp.status.value})")
                    )
                }

                // Step 3: Bind uploaded image as user avatar
                val bindPayload = buildJsonObject {
                    put("imgid", docId)
                    put("csrf_token", csrf)
                }.toString()
                val (bindBody, _) = directClient.postWeapi(
                    client,
                    withCsrfQuery(NeteaseEndpoints.URL_WEAPI_USER_AVATAR_UPLOAD, csrf),
                    bindPayload
                )
                AppLogger.i("AME_PROFILE_UPDATE", "Direct avatar bind response: $bindBody")
                val bindJson = runCatching { Json.parseToJsonElement(bindBody).asJsonObjectOrNull }.getOrNull()
                val bindCode = bindJson?.get("code")?.jsonPrimitive?.intOrNull ?: -1
                if (bindCode != 200) {
                    return Result.failure(
                        IllegalStateException(extractApiErrorMessage(bindJson, "绑定新头像失败"))
                    )
                }
                directReturnedUrl = bindJson?.get("url")?.jsonPrimitive?.contentOrNull
                    ?: bindJson?.get("data")?.asJsonObjectOrNull?.get("url")?.jsonPrimitive?.contentOrNull
            } else {
                // Proxy mode multipart upload fallback
                val response = client.post("$baseUrl/avatar/upload") {
                    parameter("timestamp", System.currentTimeMillis())
                    setBody(
                        MultiPartFormDataContent(
                            formData {
                                append(
                                    key = "imgFile",
                                    value = imageBytes,
                                    headers = Headers.build {
                                        append(HttpHeaders.ContentType, ContentType.Image.JPEG.toString())
                                        append(HttpHeaders.ContentDisposition, "filename=\"$safeFileName\"")
                                    }
                                )
                            }
                        )
                    )
                }
                val body = response.bodyAsText()
                AppLogger.i("AME_PROFILE_UPDATE", "Proxy avatar upload response: $body")
                val json = runCatching { Json.parseToJsonElement(body).asJsonObjectOrNull }.getOrNull()
                val code = json?.get("code")?.jsonPrimitive?.intOrNull
                    ?: json?.get("data")?.asJsonObjectOrNull?.get("code")?.jsonPrimitive?.intOrNull
                    ?: -1
                if (code != 200) {
                    return Result.failure(
                        IllegalStateException(extractApiErrorMessage(json, "上传头像失败"))
                    )
                }
                directReturnedUrl = json?.get("data")?.asJsonObjectOrNull?.get("url")?.jsonPrimitive?.contentOrNull
                    ?: json?.get("url")?.jsonPrimitive?.contentOrNull
            }

            // Step 4: Re-fetch getUserProfile() to confirm the new avatarUrl on NetEase
            val refreshed = getUserProfile() ?: run {
                delay(300L)
                getUserProfile()
            }
            val confirmedAvatarUrl = refreshed?.avatarUrl?.takeIf { it.isNotBlank() }
                ?: directReturnedUrl?.takeIf { it.isNotBlank() }
            if (!confirmedAvatarUrl.isNullOrBlank()) {
                Result.success(confirmedAvatarUrl)
            } else {
                Result.failure(IllegalStateException("头像已上传，但刷新网易云资料确认失败"))
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_PROFILE_UPDATE", "uploadUserAvatar failed", e)
            Result.failure(e)
        }
    }

    private suspend fun fetchVipEntitlement(userId: Long = 0L): Pair<Boolean, Int> {
        var json: JsonObject? = null
        if (isDirectMode) {
            try {
                val payload = if (userId > 0L) """{"userId":$userId}""" else "{}"
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_VIP_INFO,
                    NeteaseEndpoints.PATH_EAPI_VIP_INFO,
                    payload
                )
                json = Json.parseToJsonElement(body).asJsonObjectOrNull
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }
        if (json == null && !isDirectMode) {
            for (path in listOf("$baseUrl/vip/info/v2", "$baseUrl/vip/info")) {
                try {
                    val resp = client.get(path) {
                        if (userId > 0L) parameter("uid", userId)
                        parameter("timestamp", System.currentTimeMillis())
                    }
                    val parsed = Json.parseToJsonElement(resp.bodyAsText()).asJsonObjectOrNull
                    if (parsed != null && (parsed["code"]?.jsonPrimitive?.intOrNull == 200 || parsed["data"] != null)) {
                        json = parsed
                        break
                    }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                }
            }
        }
        if (json == null) return false to 0
        return parseVipEntitlement(json, expectedUserId = userId)
    }

    suspend fun getHomepageDragonBalls(): List<HomepageDragonBall> {
        if (isDirectMode) {
            try {
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_HOMEPAGE_DRAGON_BALL,
                    NeteaseEndpoints.PATH_EAPI_HOMEPAGE_DRAGON_BALL,
                    "{}"
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val data = json?.get("data")?.jsonArray
                if (data != null && data.isNotEmpty()) {
                    return data.mapNotNull {
                        val obj = it.asJsonObjectOrNull ?: return@mapNotNull null
                        HomepageDragonBall(
                            id = obj["id"]?.jsonPrimitive?.longOrNull ?: 0L,
                            name = obj["name"]?.jsonPrimitive?.contentOrNull ?: "",
                            iconUrl = obj["iconUrl"]?.jsonPrimitive?.contentOrNull ?: "",
                            url = obj["url"]?.jsonPrimitive?.contentOrNull ?: ""
                        )
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_HOMEPAGE", "Direct getHomepageDragonBalls failed: ${e.message}")
            }
        }
        return try {
            val response = client.get("$baseUrl/homepage/dragon/ball") {
                parameter("timestamp", System.currentTimeMillis())
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            val data = json?.get("data")?.jsonArray ?: return emptyList()
            data.mapNotNull {
                val obj = it.asJsonObjectOrNull ?: return@mapNotNull null
                HomepageDragonBall(
                    id = obj["id"]?.jsonPrimitive?.longOrNull ?: 0L,
                    name = obj["name"]?.jsonPrimitive?.contentOrNull ?: "",
                    iconUrl = obj["iconUrl"]?.jsonPrimitive?.contentOrNull ?: "",
                    url = obj["url"]?.jsonPrimitive?.contentOrNull ?: ""
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun getHomepageBlocks(): List<HomepageBlock> {
        val bodyText = if (isDirectMode) {
            try {
                directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_HOMEPAGE_BLOCK,
                    NeteaseEndpoints.PATH_EAPI_HOMEPAGE_BLOCK,
                    """{"refresh":true}"""
                )
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_HOMEPAGE", "Direct getHomepageBlocks failed: ${e.message}")
                null
            }
        } else null

        val body = bodyText ?: try {
            val response = client.get("$baseUrl/homepage/block/page") {
                parameter("refresh", true)
                parameter("timestamp", System.currentTimeMillis())
            }
            response.bodyAsText()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            return emptyList()
        }

        return parseHomepageBlocksJson(body)
    }

    internal fun parseHomepageBlocksJson(body: String): List<HomepageBlock> {
        return try {
            val rootElement = Json.parseToJsonElement(body)
            val json = if (rootElement is JsonPrimitive && rootElement.isString) {
                Json.parseToJsonElement(rootElement.content).asJsonObjectOrNull
            } else {
                rootElement.asJsonObjectOrNull
            }
            val data = json?.get("data")?.asJsonObjectOrNull
            val blocks = data?.get("blocks")?.jsonArray ?: return emptyList()
            val excludedBlocks = setOf(
                "HOMEPAGE_BANNER",
                "HOMEPAGE_BLOCK_OLD_DRAGON_BALL",
                "HOMEPAGE_VOICELIST_RCMD",
                "HOMEPAGE_PODCAST24",
                "HOMEPAGE_BLOCK_YUNCUN_PRODUCED",
                "HOMEPAGE_BLOCK_HOT_TOPIC",
                "HOMEPAGE_MUSIC_CALENDAR",
                "HOMEPAGE_BLOCK_NEW_HOT_COMMENT",
                "HOMEPAGE_VOICEBOOK_RCMD"
            )

            blocks.mapNotNull { blockElement ->
                val block = blockElement.asJsonObjectOrNull ?: return@mapNotNull null
                val blockCode = block["blockCode"]?.jsonPrimitive?.contentOrNull ?: ""
                if (blockCode in excludedBlocks) return@mapNotNull null

                val uiElement = block["uiElement"]?.asJsonObjectOrNull
                val title = uiElement?.get("subTitle")?.asJsonObjectOrNull?.get("title")?.jsonPrimitive?.contentOrNull
                    ?: uiElement?.get("mainTitle")?.asJsonObjectOrNull?.get("title")?.jsonPrimitive?.contentOrNull
                    ?: ""

                val creativesElement = block["creatives"]?.jsonArray ?: return@mapNotNull null
                val creativesList = mutableListOf<HomepageBlock.Creative>()

                for (creativeElement in creativesElement) {
                    val creative = creativeElement.asJsonObjectOrNull ?: continue
                    val creativeType = creative["creativeType"]?.jsonPrimitive?.contentOrNull ?: ""
                    val creativeAction = creative["action"]?.jsonPrimitive?.contentOrNull ?: ""
                    val creativeActionType = creative["actionType"]?.jsonPrimitive?.contentOrNull ?: ""
                    val creativeLogInfo = creative["logInfo"]?.jsonPrimitive?.contentOrNull
                    val resources = creative["resources"]?.jsonArray ?: continue
                    if (resources.isEmpty()) continue

                    val firstResType = resources[0].asJsonObjectOrNull
                        ?.get("resourceType")?.jsonPrimitive?.contentOrNull ?: "list"

                    // 单曲推荐卡片（如风格精选、新歌）每个 creative 内含多首单曲 resource，展开以便单独点击起播；
                    // 歌单类卡片（如 scroll_playlist）只取首个主歌单 resource
                    val targetResources = if (firstResType.equals("song", ignoreCase = true)) {
                        resources.mapNotNull { it.asJsonObjectOrNull }
                    } else {
                        listOfNotNull(resources[0].asJsonObjectOrNull)
                    }

                    for (resource in targetResources) {
                        val resourceType = resource["resourceType"]?.jsonPrimitive?.contentOrNull?.ifBlank { "list" } ?: "list"
                        if (!resourceType.equals("list", ignoreCase = true) &&
                            !resourceType.equals("song", ignoreCase = true)
                        ) {
                            continue
                        }

                        val resourceId = resource["resourceId"]?.jsonPrimitive?.contentOrNull ?: ""
                        if (resourceId.isBlank()) continue

                        val creativeUiElement = creative["uiElement"]?.asJsonObjectOrNull
                        val resourceUiElement = resource["uiElement"]?.asJsonObjectOrNull
                        val creativeTitle = resourceUiElement?.get("mainTitle")?.asJsonObjectOrNull?.get("title")?.jsonPrimitive?.contentOrNull
                            ?: creativeUiElement?.get("mainTitle")?.asJsonObjectOrNull?.get("title")?.jsonPrimitive?.contentOrNull
                            ?: ""
                        val imageUrl = resourceUiElement?.get("image")?.asJsonObjectOrNull?.get("imageUrl")?.jsonPrimitive?.contentOrNull
                            ?: creativeUiElement?.get("image")?.asJsonObjectOrNull?.get("imageUrl")?.jsonPrimitive?.contentOrNull
                            ?: ""
                        val extInfo = resource["resourceExtInfo"]?.asJsonObjectOrNull
                        val playCount = extInfo?.get("playCount")?.jsonPrimitive?.longOrNull ?: 0L
                        val specialType = extInfo?.get("specialType")?.jsonPrimitive?.intOrNull ?: 0
                        val action = resource["action"]?.jsonPrimitive?.contentOrNull?.ifBlank { creativeAction } ?: creativeAction
                        val actionType = resource["actionType"]?.jsonPrimitive?.contentOrNull?.ifBlank { creativeActionType } ?: creativeActionType

                        val logInfoRaw = resource["logInfo"]?.jsonPrimitive?.contentOrNull ?: creativeLogInfo
                        val relatedSongId = extractRelatedSongId(logInfoRaw)

                        val isSongResource = resourceType.equals("song", ignoreCase = true) ||
                            creativeType.contains("SONG", ignoreCase = true)

                        val seedSongId = when {
                            isSongResource -> resourceId
                            !relatedSongId.isNullOrBlank() -> relatedSongId
                            else -> null
                        }

                        val seedSong = if (isSongResource) {
                            val rawSongObj = extInfo?.get("song")?.asJsonObjectOrNull
                                ?: extInfo?.get("songData")?.asJsonObjectOrNull
                            val parsed = parseSong(rawSongObj)
                            if (parsed != null) {
                                if (parsed.coverUrl.isNullOrBlank() && imageUrl.isNotBlank()) {
                                    parsed.copy(coverUrl = imageUrl)
                                } else {
                                    parsed
                                }
                            } else {
                                val artists = extInfo?.get("artists")?.jsonArray?.mapNotNull {
                                    it.asJsonObjectOrNull?.get("name")?.jsonPrimitive?.contentOrNull
                                }?.joinToString("/") ?: ""
                                PlayableMedia.Online(
                                    id = resourceId,
                                    title = creativeTitle.ifBlank { "推荐单曲" },
                                    artist = artists,
                                    album = "",
                                    coverUrl = imageUrl.ifBlank { null }
                                )
                            }
                        } else null

                        creativesList.add(
                            HomepageBlock.Creative(
                                creativeType = creativeType,
                                title = creativeTitle,
                                imageUrl = imageUrl,
                                resourceId = resourceId,
                                playCount = playCount,
                                resourceType = resourceType,
                                action = action,
                                actionType = actionType,
                                seedSongId = seedSongId,
                                seedSong = seedSong,
                                specialType = specialType
                            )
                        )
                    }
                }

                if (creativesList.isEmpty()) return@mapNotNull null

                HomepageBlock(
                    blockCode = blockCode,
                    title = title,
                    creatives = creativesList
                )
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_HOMEPAGE", "getHomepageBlocks Error", e)
            emptyList()
        }
    }

    private fun extractRelatedSongId(logInfoRaw: String?): String? {
        if (logInfoRaw.isNullOrBlank()) return null
        return try {
            val logObj = Json.parseToJsonElement(logInfoRaw).asJsonObjectOrNull ?: return null
            logObj["relatedSong"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 获取相似推荐歌曲（用于单曲漫游与带种子歌曲的雷达歌单无限续播）
     */
    suspend fun getSimiSongs(songId: String): List<PlayableMedia.Online> {
        if (songId.isBlank()) return emptyList()
        if (isDirectMode) {
            try {
                val songIdLong = songId.toLongOrNull() ?: 0L
                val payload = buildJsonObject {
                    put("songid", songIdLong)
                    put("limit", 50)
                    put("offset", 0)
                }.toString()
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_SIMI_SONG,
                    NeteaseEndpoints.PATH_EAPI_SIMI_SONG,
                    payload
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val songs = json?.get("songs")?.jsonArray
                if (songs != null && songs.isNotEmpty()) {
                    val parsed = songs.mapNotNull { parseSong(it.asJsonObjectOrNull) }
                    if (parsed.isNotEmpty()) return parsed
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_INFINITE_PLAY", "Direct EAPI getSimiSongs failed: ${e.message}")
            }

            try {
                val songIdLong = songId.toLongOrNull() ?: 0L
                val payload = buildJsonObject {
                    put("songid", songIdLong)
                    put("limit", 50)
                    put("offset", 0)
                    put("csrf_token", "")
                }.toString()
                val (body, _) = directClient.postWeapi(
                    client,
                    NeteaseEndpoints.URL_WEAPI_SIMI_SONG,
                    payload
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val songs = json?.get("songs")?.jsonArray
                if (songs != null && songs.isNotEmpty()) {
                    val parsed = songs.mapNotNull { parseSong(it.asJsonObjectOrNull) }
                    if (parsed.isNotEmpty()) return parsed
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_INFINITE_PLAY", "Direct WEAPI getSimiSongs failed: ${e.message}")
            }
        }

        return try {
            val response = client.get("$baseUrl/simi/song") {
                parameter("id", songId)
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            val songs = json?.get("songs")?.jsonArray ?: return emptyList()
            songs.mapNotNull { parseSong(it.asJsonObjectOrNull) }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            emptyList()
        }
    }

    /**
     * 获取私人 FM 推荐歌曲（用于私人 FM 无限推荐队列）
     */
    suspend fun getPersonalFmSongs(): List<PlayableMedia.Online> {
        if (isDirectMode) {
            try {
                val (body, _) = directClient.postWeapi(
                    client,
                    NeteaseEndpoints.URL_WEAPI_PERSONAL_FM,
                    """{"csrf_token":""}"""
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val data = json?.get("data")?.jsonArray
                if (data != null && data.isNotEmpty()) {
                    val parsed = data.mapNotNull { parseSong(it.asJsonObjectOrNull) }
                    if (parsed.isNotEmpty()) return parsed
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_INFINITE_PLAY", "Direct WEAPI getPersonalFmSongs failed: ${e.message}")
            }

            try {
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_PERSONAL_FM,
                    NeteaseEndpoints.PATH_EAPI_PERSONAL_FM,
                    "{}"
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val data = json?.get("data")?.jsonArray
                if (data != null && data.isNotEmpty()) {
                    val parsed = data.mapNotNull { parseSong(it.asJsonObjectOrNull) }
                    if (parsed.isNotEmpty()) return parsed
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_INFINITE_PLAY", "Direct EAPI getPersonalFmSongs failed: ${e.message}")
            }
        }

        return try {
            val response = client.get("$baseUrl/personal_fm") {
                parameter("timestamp", System.currentTimeMillis())
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            val data = json?.get("data")?.jsonArray ?: return emptyList()
            data.mapNotNull { parseSong(it.asJsonObjectOrNull) }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            emptyList()
        }
    }

    /**
     * 获取心动模式智能推荐列表（用于心动模式无限推荐队列）
     */
    suspend fun getIntelligenceList(
        playlistId: Long,
        songId: String,
        startMusicId: String = songId
    ): List<PlayableMedia.Online> {
        if (playlistId <= 0L || songId.isBlank()) return emptyList()
        if (isDirectMode) {
            try {
                val payload = buildJsonObject {
                    put("songId", songId)
                    put("type", "fromPlayOne")
                    put("playlistId", playlistId)
                    put("startMusicId", startMusicId.ifBlank { songId })
                    put("count", 1)
                }.toString()
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_INTELLIGENCE_LIST,
                    NeteaseEndpoints.PATH_EAPI_INTELLIGENCE_LIST,
                    payload
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val data = json?.get("data")?.jsonArray
                if (data != null && data.isNotEmpty()) {
                    val parsed = data.mapNotNull { item ->
                        val itemObj = item.asJsonObjectOrNull ?: return@mapNotNull null
                        val songObj = itemObj["songInfo"]?.asJsonObjectOrNull ?: itemObj
                        parseSong(songObj)
                    }
                    if (parsed.isNotEmpty()) return parsed
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_INFINITE_PLAY", "Direct EAPI getIntelligenceList failed: ${e.message}")
            }

            try {
                val payload = buildJsonObject {
                    put("songId", songId)
                    put("type", "fromPlayOne")
                    put("playlistId", playlistId)
                    put("startMusicId", startMusicId.ifBlank { songId })
                    put("count", 1)
                    put("csrf_token", "")
                }.toString()
                val (body, _) = directClient.postWeapi(
                    client,
                    NeteaseEndpoints.URL_WEAPI_INTELLIGENCE_LIST,
                    payload
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val data = json?.get("data")?.jsonArray
                if (data != null && data.isNotEmpty()) {
                    val parsed = data.mapNotNull { item ->
                        val itemObj = item.asJsonObjectOrNull ?: return@mapNotNull null
                        val songObj = itemObj["songInfo"]?.asJsonObjectOrNull ?: itemObj
                        parseSong(songObj)
                    }
                    if (parsed.isNotEmpty()) return parsed
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_INFINITE_PLAY", "Direct WEAPI getIntelligenceList failed: ${e.message}")
            }
        }

        return try {
            val response = client.get("$baseUrl/playmode/intelligence/list") {
                parameter("id", songId)
                parameter("pid", playlistId)
                parameter("sid", startMusicId.ifBlank { songId })
                parameter("timestamp", System.currentTimeMillis())
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            val data = json?.get("data")?.jsonArray ?: return emptyList()
            data.mapNotNull { item ->
                val itemObj = item.asJsonObjectOrNull ?: return@mapNotNull null
                val songObj = itemObj["songInfo"]?.asJsonObjectOrNull ?: itemObj
                parseSong(songObj)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            emptyList()
        }
    }

    suspend fun getDailyRecommendPlaylists(): List<NcmUserPlaylist> {
        if (isDirectMode) {
            try {
                val (body, _) = directClient.postWeapi(
                    client,
                    NeteaseEndpoints.URL_WEAPI_RECOMMEND_RESOURCE,
                    """{"csrf_token":""}"""
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val recommend = json?.get("recommend")?.jsonArray
                if (recommend != null) {
                    return recommend.mapNotNull {
                        val obj = it.asJsonObjectOrNull ?: return@mapNotNull null
                        NcmUserPlaylist(
                            id = obj["id"]?.jsonPrimitive?.longOrNull ?: 0L,
                            name = obj["name"]?.jsonPrimitive?.contentOrNull ?: "",
                            coverImgUrl = obj["picUrl"]?.jsonPrimitive?.contentOrNull ?: "",
                            trackCount = obj["trackCount"]?.jsonPrimitive?.intOrNull ?: 0,
                            playCount = obj["playcount"]?.jsonPrimitive?.longOrNull ?: 0L,
                            creatorName = obj["creator"]?.asJsonObjectOrNull?.get("nickname")?.jsonPrimitive?.contentOrNull ?: "",
                            description = obj["copywriter"]?.jsonPrimitive?.contentOrNull ?: ""
                        )
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_PLAYLIST_DEBUG", "Direct getDailyRecommendPlaylists failed: ${e.message}")
            }
        }
        return try {
            val response = client.get("$baseUrl/recommend/resource") {
                parameter("timestamp", System.currentTimeMillis())
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            val recommend = json?.get("recommend")?.jsonArray ?: return emptyList()
            recommend.mapNotNull {
                val obj = it.asJsonObjectOrNull ?: return@mapNotNull null
                NcmUserPlaylist(
                    id = obj["id"]?.jsonPrimitive?.longOrNull ?: 0L,
                    name = obj["name"]?.jsonPrimitive?.contentOrNull ?: "",
                    coverImgUrl = obj["picUrl"]?.jsonPrimitive?.contentOrNull ?: "",
                    trackCount = obj["trackCount"]?.jsonPrimitive?.intOrNull ?: 0,
                    playCount = obj["playcount"]?.jsonPrimitive?.longOrNull ?: 0L,
                    creatorName = obj["creator"]?.asJsonObjectOrNull?.get("nickname")?.jsonPrimitive?.contentOrNull ?: "",
                    description = obj["copywriter"]?.jsonPrimitive?.contentOrNull ?: ""
                )
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            emptyList()
        }
    }

    suspend fun getHighQualityPlaylists(): List<NcmUserPlaylist> {
        if (isDirectMode) {
            try {
                val payload = buildJsonObject {
                    put("cat", "全部")
                    put("limit", 30)
                    put("lasttime", 0)
                    put("total", true)
                    put("csrf_token", "")
                }.toString()
                val (body, _) = directClient.postWeapi(
                    client,
                    NeteaseEndpoints.URL_WEAPI_TOP_PLAYLIST_HIGHQUALITY,
                    payload
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val playlists = json?.get("playlists")?.jsonArray
                if (playlists != null) {
                    return playlists.mapNotNull {
                        val obj = it.asJsonObjectOrNull ?: return@mapNotNull null
                        NcmUserPlaylist(
                            id = obj["id"]?.jsonPrimitive?.longOrNull ?: 0L,
                            name = obj["name"]?.jsonPrimitive?.contentOrNull ?: "",
                            coverImgUrl = obj["coverImgUrl"]?.jsonPrimitive?.contentOrNull ?: "",
                            trackCount = obj["trackCount"]?.jsonPrimitive?.intOrNull ?: 0,
                            playCount = obj["playCount"]?.jsonPrimitive?.longOrNull ?: 0L,
                            creatorName = obj["creator"]?.asJsonObjectOrNull?.get("nickname")?.jsonPrimitive?.contentOrNull ?: "",
                            description = obj["copywriter"]?.jsonPrimitive?.contentOrNull ?: ""
                        )
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_PLAYLIST_DEBUG", "Direct getHighQualityPlaylists failed: ${e.message}")
            }
        }
        return try {
            val response = client.get("$baseUrl/top/playlist/highquality") {
                parameter("limit", 30)
                parameter("timestamp", System.currentTimeMillis())
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            val playlists = json?.get("playlists")?.jsonArray ?: return emptyList()
            playlists.mapNotNull {
                val obj = it.asJsonObjectOrNull ?: return@mapNotNull null
                NcmUserPlaylist(
                    id = obj["id"]?.jsonPrimitive?.longOrNull ?: 0L,
                    name = obj["name"]?.jsonPrimitive?.contentOrNull ?: "",
                    coverImgUrl = obj["coverImgUrl"]?.jsonPrimitive?.contentOrNull ?: "",
                    trackCount = obj["trackCount"]?.jsonPrimitive?.intOrNull ?: 0,
                    playCount = obj["playCount"]?.jsonPrimitive?.longOrNull ?: 0L,
                    creatorName = obj["creator"]?.asJsonObjectOrNull?.get("nickname")?.jsonPrimitive?.contentOrNull ?: "",
                    description = obj["copywriter"]?.jsonPrimitive?.contentOrNull ?: ""
                )
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            emptyList()
        }
    }

    suspend fun getDailyRecommendSongs(): List<PlayableMedia.Online> {
        if (isDirectMode) {
            try {
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_RECOMMEND_SONGS,
                    NeteaseEndpoints.PATH_EAPI_RECOMMEND_SONGS,
                    "{}"
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val data = json?.get("data")?.asJsonObjectOrNull
                val dailySongs = data?.get("dailySongs")?.jsonArray
                    ?: json?.get("recommend")?.jsonArray
                if (dailySongs != null) {
                    val list = dailySongs.mapNotNull { parseSong(it.asJsonObjectOrNull) }
                    if (list.isNotEmpty()) return list
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_PLAYLIST_DEBUG", "Direct getDailyRecommendSongs failed: ${e.message}")
            }
        }
        return try {
            val response = client.get("$baseUrl/recommend/songs") {
                parameter("timestamp", System.currentTimeMillis())
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            val data = json?.get("data")?.asJsonObjectOrNull
            val dailySongs = data?.get("dailySongs")?.jsonArray ?: return emptyList()
            dailySongs.mapNotNull { parseSong(it.asJsonObjectOrNull) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun getUserPlaylists(uid: Long): List<NcmUserPlaylist> {
        val pageSize = 200
        if (isDirectMode) {
            try {
                val targetUid = if (uid > 0L) uid else (sessionManager?.getUserProfile()?.userId ?: 0L)
                val all = mutableListOf<NcmUserPlaylist>()
                var offset = 0
                var hasMore = true
                while (hasMore && offset < 10000) {
                    val payload = buildJsonObject {
                        put("uid", targetUid)
                        put("limit", pageSize)
                        put("offset", offset)
                    }.toString()
                    val body = directClient.postEapi(
                        client,
                        NeteaseEndpoints.URL_EAPI_USER_PLAYLIST,
                        NeteaseEndpoints.PATH_EAPI_USER_PLAYLIST,
                        payload
                    )
                    val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                    val playlists = json?.get("playlist")?.jsonArray ?: break
                    val page = playlists.mapNotNull {
                        val obj = it.asJsonObjectOrNull ?: return@mapNotNull null
                        val id = obj["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                        val creatorObj = obj["creator"]?.asJsonObjectOrNull
                        val creatorUid = creatorObj?.get("userId")?.jsonPrimitive?.longOrNull ?: 0L
                        val isSubscribed = obj["subscribed"]?.jsonPrimitive?.booleanOrNull
                            ?: (targetUid > 0L && creatorUid > 0L && creatorUid != targetUid)
                        NcmUserPlaylist(
                            id = id,
                            name = obj["name"]?.jsonPrimitive?.contentOrNull ?: "",
                            coverImgUrl = obj["coverImgUrl"]?.jsonPrimitive?.contentOrNull ?: "",
                            trackCount = obj["trackCount"]?.jsonPrimitive?.intOrNull ?: 0,
                            playCount = obj["playCount"]?.jsonPrimitive?.longOrNull ?: 0L,
                            creatorName = creatorObj?.get("nickname")?.jsonPrimitive?.contentOrNull ?: "",
                            description = obj["description"]?.jsonPrimitive?.contentOrNull ?: "",
                            creatorUserId = creatorUid,
                            subscribed = isSubscribed,
                            tags = obj["tags"]?.jsonArray?.mapNotNull { t ->
                                t.jsonPrimitive.contentOrNull?.takeIf { s -> s.isNotBlank() }
                            } ?: emptyList(),
                            privacy = obj["privacy"]?.jsonPrimitive?.intOrNull ?: 0
                        )
                    }
                    all.addAll(page)
                    val moreFlag = json?.get("more")?.jsonPrimitive?.booleanOrNull
                    if (page.isEmpty() || (moreFlag == false) || (moreFlag == null && page.size < pageSize)) {
                        hasMore = false
                    } else {
                        offset += page.size
                    }
                }
                if (all.isNotEmpty()) return all.distinctBy { it.id }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_PLAYLIST_DEBUG", "Direct getUserPlaylists failed: ${e.message}")
            }
        }
        return try {
            AppLogger.i("AME_PLAYLIST_DEBUG", "getUserPlaylists requesting with uid=$uid")
            val all = mutableListOf<NcmUserPlaylist>()
            var offset = 0
            var hasMore = true
            while (hasMore && offset < 10000) {
                val response = client.get("$baseUrl/user/playlist") {
                    if (uid > 0L) parameter("uid", uid)
                    parameter("limit", pageSize)
                    parameter("offset", offset)
                    parameter("timestamp", System.currentTimeMillis())
                }
                val body = response.bodyAsText()
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val playlists = json?.get("playlist")?.jsonArray ?: break
                val page = playlists.mapNotNull {
                    val obj = it.asJsonObjectOrNull ?: return@mapNotNull null
                    val id = obj["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                    val creatorObj = obj["creator"]?.asJsonObjectOrNull
                    val creatorUid = creatorObj?.get("userId")?.jsonPrimitive?.longOrNull ?: 0L
                    val isSubscribed = obj["subscribed"]?.jsonPrimitive?.booleanOrNull
                        ?: (uid > 0L && creatorUid > 0L && creatorUid != uid)
                    NcmUserPlaylist(
                        id = id,
                        name = obj["name"]?.jsonPrimitive?.contentOrNull ?: "",
                        coverImgUrl = obj["coverImgUrl"]?.jsonPrimitive?.contentOrNull ?: "",
                        trackCount = obj["trackCount"]?.jsonPrimitive?.intOrNull ?: 0,
                        playCount = obj["playCount"]?.jsonPrimitive?.longOrNull ?: 0L,
                        creatorName = creatorObj?.get("nickname")?.jsonPrimitive?.contentOrNull ?: "",
                        description = obj["description"]?.jsonPrimitive?.contentOrNull ?: "",
                        creatorUserId = creatorUid,
                        subscribed = isSubscribed,
                        tags = obj["tags"]?.jsonArray?.mapNotNull { t ->
                            t.jsonPrimitive.contentOrNull?.takeIf { s -> s.isNotBlank() }
                        } ?: emptyList(),
                        privacy = obj["privacy"]?.jsonPrimitive?.intOrNull ?: 0
                    )
                }
                all.addAll(page)
                val moreFlag = json?.get("more")?.jsonPrimitive?.booleanOrNull
                if (page.isEmpty() || (moreFlag == false) || (moreFlag == null && page.size < pageSize)) {
                    hasMore = false
                } else {
                    offset += page.size
                }
            }
            all.distinctBy { it.id }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_PLAYLIST_DEBUG", "getUserPlaylists Exception", e)
            emptyList()
        }
    }

    /**
     * 获取账户内自行创建的云端歌单。
     */
    suspend fun getUserCreatedPlaylists(uid: Long): List<NcmUserPlaylist> {
        val targetUid = if (uid > 0L) uid else (sessionManager?.getUserProfile()?.userId ?: 0L)
        return getUserPlaylists(targetUid).filter { playlist ->
            !playlist.subscribed && (targetUid <= 0L || playlist.creatorUserId <= 0L || playlist.creatorUserId == targetUid)
        }
    }

    /**
     * 获取账户内收藏的他人云端歌单。
     */
    suspend fun getUserSubscribedPlaylists(uid: Long): List<NcmUserPlaylist> {
        val targetUid = if (uid > 0L) uid else (sessionManager?.getUserProfile()?.userId ?: 0L)
        return getUserPlaylists(targetUid).filter { playlist ->
            playlist.subscribed || (targetUid > 0L && playlist.creatorUserId > 0L && playlist.creatorUserId != targetUid)
        }
    }

    /**
     * 获取账户内收藏的云端专辑列表 (Netease API: /api/album/sublist)。
     */
    suspend fun getUserSubscribedAlbums(): List<NcmAlbum> {
        val pageSize = 100
        if (isDirectMode) {
            try {
                val all = mutableListOf<NcmAlbum>()
                var offset = 0
                var hasMore = true
                while (hasMore && offset < 5000) {
                    val payload = buildJsonObject {
                        put("limit", pageSize)
                        put("offset", offset)
                        put("total", true)
                    }.toString()
                    val body = directClient.postEapi(
                        client,
                        NeteaseEndpoints.URL_EAPI_ALBUM_SUBLIST,
                        NeteaseEndpoints.PATH_EAPI_ALBUM_SUBLIST,
                        payload
                    )
                    val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                    val data = json?.get("data")?.jsonArray ?: break
                    val page = data.mapNotNull { parseAlbum(it.asJsonObjectOrNull) }
                    all.addAll(page)
                    val moreFlag = json["hasMore"]?.jsonPrimitive?.booleanOrNull
                    if (page.isEmpty() || moreFlag == false || (moreFlag == null && page.size < pageSize)) {
                        hasMore = false
                    } else {
                        offset += page.size
                    }
                }
                return all.distinctBy { it.id }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_PLAYLIST_DEBUG", "Direct getUserSubscribedAlbums failed: ${e.message}")
            }
        }
        return try {
            val all = mutableListOf<NcmAlbum>()
            var offset = 0
            var hasMore = true
            while (hasMore && offset < 5000) {
                val response = client.get("$baseUrl/album/sublist") {
                    parameter("limit", pageSize)
                    parameter("offset", offset)
                    parameter("timestamp", System.currentTimeMillis())
                }
                val body = response.bodyAsText()
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val data = json?.get("data")?.jsonArray ?: break
                val page = data.mapNotNull { parseAlbum(it.asJsonObjectOrNull) }
                all.addAll(page)
                val moreFlag = json["hasMore"]?.jsonPrimitive?.booleanOrNull
                if (page.isEmpty() || moreFlag == false || (moreFlag == null && page.size < pageSize)) {
                    hasMore = false
                } else {
                    offset += page.size
                }
            }
            all.distinctBy { it.id }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_PLAYLIST_DEBUG", "getUserSubscribedAlbums Exception", e)
            emptyList()
        }
    }

    /**
     * 一次性拉取账户内自行创建的歌单、收藏的歌单与收藏的专辑。
     */
    suspend fun getUserCloudLibrary(uid: Long): UserCloudLibrary {
        val targetUid = if (uid > 0L) uid else (sessionManager?.getUserProfile()?.userId ?: 0L)
        val allPlaylists = getUserPlaylists(targetUid)
        val created = allPlaylists.filter { playlist ->
            !playlist.subscribed && (targetUid <= 0L || playlist.creatorUserId <= 0L || playlist.creatorUserId == targetUid)
        }
        val subscribed = allPlaylists.filter { playlist ->
            playlist.subscribed || (targetUid > 0L && playlist.creatorUserId > 0L && playlist.creatorUserId != targetUid)
        }
        val albums = getUserSubscribedAlbums()
        return UserCloudLibrary(
            createdPlaylists = created,
            subscribedPlaylists = subscribed,
            subscribedAlbums = albums
        )
    }

    /**
     * 在网易云账户上新建云端歌单 (Netease API: /api/playlist/create)。
     */
    suspend fun createCloudPlaylist(name: String, privacy: Boolean = false): NcmUserPlaylist? {
        val trimmedName = name.trim()
        if (trimmedName.isBlank()) return null
        val privacyValue = if (privacy) 10 else 0
        val currentProfile = sessionManager?.getUserProfile()

        fun parseCreatedResponse(body: String): NcmUserPlaylist? {
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull ?: return null
            val code = json["code"]?.jsonPrimitive?.intOrNull ?: 0
            if (code != 200) return null
            val plObj = json["playlist"]?.asJsonObjectOrNull
            val id = plObj?.get("id")?.jsonPrimitive?.longOrNull
                ?: json["id"]?.jsonPrimitive?.longOrNull
                ?: return null
            val creatorObj = plObj?.get("creator")?.asJsonObjectOrNull
            return NcmUserPlaylist(
                id = id,
                name = plObj?.get("name")?.jsonPrimitive?.contentOrNull?.ifBlank { trimmedName } ?: trimmedName,
                coverImgUrl = plObj?.get("coverImgUrl")?.jsonPrimitive?.contentOrNull ?: "",
                trackCount = plObj?.get("trackCount")?.jsonPrimitive?.intOrNull ?: 0,
                playCount = plObj?.get("playCount")?.jsonPrimitive?.longOrNull ?: 0L,
                creatorName = creatorObj?.get("nickname")?.jsonPrimitive?.contentOrNull
                    ?: currentProfile?.nickname.orEmpty(),
                description = plObj?.get("description")?.jsonPrimitive?.contentOrNull ?: "",
                creatorUserId = creatorObj?.get("userId")?.jsonPrimitive?.longOrNull
                    ?: currentProfile?.userId ?: 0L,
                subscribed = false
            )
        }

        if (isDirectMode) {
            try {
                val payload = buildJsonObject {
                    put("name", trimmedName)
                    put("privacy", privacyValue)
                    put("type", "NORMAL")
                }.toString()
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_PLAYLIST_CREATE,
                    NeteaseEndpoints.PATH_EAPI_PLAYLIST_CREATE,
                    payload
                )
                parseCreatedResponse(body)?.let { created ->
                    AppLogger.i("AME_CLOUD_SYNC", "Direct EAPI createCloudPlaylist success: id=${created.id}, name=${created.name}")
                    return created
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_CLOUD_SYNC", "Direct EAPI createCloudPlaylist failed: ${e.message}")
            }

            try {
                val payload = buildJsonObject {
                    put("name", trimmedName)
                    put("privacy", privacyValue)
                    put("type", "NORMAL")
                    put("csrf_token", "")
                }.toString()
                val (body, _) = directClient.postWeapi(
                    client,
                    NeteaseEndpoints.URL_WEAPI_PLAYLIST_CREATE,
                    payload
                )
                parseCreatedResponse(body)?.let { created ->
                    AppLogger.i("AME_CLOUD_SYNC", "Direct WEAPI createCloudPlaylist success: id=${created.id}, name=${created.name}")
                    return created
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_CLOUD_SYNC", "Direct WEAPI createCloudPlaylist failed: ${e.message}")
            }
        }

        return try {
            val response = client.get("$baseUrl/playlist/create") {
                parameter("name", trimmedName)
                if (privacy) parameter("privacy", "10")
                parameter("type", "NORMAL")
                parameter("timestamp", System.currentTimeMillis())
            }
            val body = response.bodyAsText()
            parseCreatedResponse(body)?.also { created ->
                AppLogger.i("AME_CLOUD_SYNC", "createCloudPlaylist success: id=${created.id}, name=${created.name}")
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_CLOUD_SYNC", "createCloudPlaylist failed: ${e.message}", e)
            null
        }
    }

data class NcmPlaylistDetailResult(
    val playlist: NcmUserPlaylist?,
    val tracks: List<PlayableMedia.Online>
)

    /**
     * 全量循环分页拉取歌单曲目及歌单详情，带 10s 超时防护与实时 (fetched/total) 进度回调
     */
    suspend fun getPlaylistDetailAndTracks(
        playlistId: Long,
        totalCount: Int = 0,
        onProgress: ((fetched: Int, total: Int) -> Unit)? = null
    ): NcmPlaylistDetailResult {
        var parsedPlaylistMeta: NcmUserPlaylist? = null

        if (isDirectMode) {
            try {
                val payload = buildJsonObject {
                    put("id", playlistId)
                    put("n", 100000)
                    put("s", 8)
                }.toString()
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_PLAYLIST_DETAIL,
                    NeteaseEndpoints.PATH_EAPI_PLAYLIST_DETAIL,
                    payload
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val playlist = json?.get("playlist")?.asJsonObjectOrNull
                if (playlist != null) {
                    parsedPlaylistMeta = NcmUserPlaylist(
                        id = playlist.get("id")?.jsonPrimitive?.longOrNull ?: playlistId,
                        name = playlist.get("name")?.jsonPrimitive?.contentOrNull ?: "",
                        coverImgUrl = playlist.get("coverImgUrl")?.jsonPrimitive?.contentOrNull ?: "",
                        trackCount = playlist.get("trackCount")?.jsonPrimitive?.intOrNull ?: 0,
                        playCount = playlist.get("playCount")?.jsonPrimitive?.longOrNull ?: 0L,
                        creatorName = playlist.get("creator")?.asJsonObjectOrNull?.get("nickname")?.jsonPrimitive?.contentOrNull ?: "",
                        description = playlist.get("description")?.jsonPrimitive?.contentOrNull ?: ""
                    )
                }
                val trackIdsArray = playlist?.get("trackIds")?.jsonArray
                val tracksArray = playlist?.get("tracks")?.jsonArray

                if (tracksArray != null && (trackIdsArray == null || tracksArray.size >= trackIdsArray.size)) {
                    val songs = tracksArray.mapNotNull { parseSong(it.asJsonObjectOrNull) }
                    val expectedTotal = if (totalCount > 0) totalCount else songs.size
                    onProgress?.invoke(songs.size, expectedTotal)
                    return NcmPlaylistDetailResult(parsedPlaylistMeta, songs)
                }

                if (trackIdsArray != null && trackIdsArray.isNotEmpty()) {
                    val allTrackIds = trackIdsArray.mapNotNull { it.asJsonObjectOrNull?.get("id")?.jsonPrimitive?.longOrNull?.toString() }
                    val allSongs = mutableListOf<PlayableMedia.Online>()
                    val chunkSize = 200
                    for (i in allTrackIds.indices step chunkSize) {
                        val chunk = allTrackIds.subList(i, minOf(i + chunkSize, allTrackIds.size))
                        val fetched = getSongDetails(chunk)
                        allSongs.addAll(fetched)
                        val expectedTotal = if (totalCount > 0) totalCount else allTrackIds.size
                        onProgress?.invoke(allSongs.size, expectedTotal)
                    }
                    if (allSongs.isNotEmpty()) return NcmPlaylistDetailResult(parsedPlaylistMeta, allSongs)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_PLAYLIST_DEBUG", "Direct getPlaylistTracks failed: ${e.message}")
            }
        }

        val allSongs = mutableListOf<PlayableMedia.Online>()
        val limit = 200
        var offset = 0
        var hasMore = true

        while (hasMore && offset < 100000) {
            try {
                AppLogger.d("AME_PLAYLIST_DEBUG", "getPlaylistTracks requesting playlistId=$playlistId, limit=$limit, offset=$offset")
                val response = withTimeoutOrNull(15_000L) {
                    client.get("$baseUrl/playlist/track/all") {
                        parameter("id", playlistId)
                        parameter("limit", limit)
                        parameter("offset", offset)
                        parameter("timestamp", System.currentTimeMillis())
                    }
                }

                if (response == null) {
                    AppLogger.w("AME_PLAYLIST_DEBUG", "getPlaylistTracks request timeout at offset=$offset")
                    hasMore = false
                    break
                }

                val body = response.bodyAsText()
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val songsArray = json?.get("songs")?.jsonArray

                if (songsArray.isNullOrEmpty()) {
                    if (offset == 0) {
                        val detailResp = withTimeoutOrNull(15_000L) {
                            client.get("$baseUrl/playlist/detail") {
                                parameter("id", playlistId)
                                parameter("timestamp", System.currentTimeMillis())
                            }
                        }
                        val detailBody = detailResp?.bodyAsText() ?: ""
                        val detailJson = Json.parseToJsonElement(detailBody).asJsonObjectOrNull
                        val detailPlaylist = detailJson?.get("playlist")?.asJsonObjectOrNull
                        if (parsedPlaylistMeta == null && detailPlaylist != null) {
                            parsedPlaylistMeta = NcmUserPlaylist(
                                id = detailPlaylist.get("id")?.jsonPrimitive?.longOrNull ?: playlistId,
                                name = detailPlaylist.get("name")?.jsonPrimitive?.contentOrNull ?: "",
                                coverImgUrl = detailPlaylist.get("coverImgUrl")?.jsonPrimitive?.contentOrNull ?: "",
                                trackCount = detailPlaylist.get("trackCount")?.jsonPrimitive?.intOrNull ?: 0,
                                playCount = detailPlaylist.get("playCount")?.jsonPrimitive?.longOrNull ?: 0L,
                                creatorName = detailPlaylist.get("creator")?.asJsonObjectOrNull?.get("nickname")?.jsonPrimitive?.contentOrNull ?: "",
                                description = detailPlaylist.get("description")?.jsonPrimitive?.contentOrNull ?: ""
                            )
                        }
                        val detailTrackIds = detailPlaylist?.get("trackIds")?.jsonArray
                        val detailTracks = detailPlaylist?.get("tracks")?.jsonArray
                        if (detailTrackIds != null && detailTrackIds.size > (detailTracks?.size ?: 0)) {
                            val allTrackIds = detailTrackIds.mapNotNull {
                                it.asJsonObjectOrNull?.get("id")?.jsonPrimitive?.longOrNull?.toString()
                            }
                            val chunkSize = 200
                            for (i in allTrackIds.indices step chunkSize) {
                                val chunk = allTrackIds.subList(i, minOf(i + chunkSize, allTrackIds.size))
                                allSongs.addAll(getSongDetails(chunk))
                                val expectedTotal = maxOf(totalCount, parsedPlaylistMeta?.trackCount ?: 0, allTrackIds.size)
                                onProgress?.invoke(allSongs.size, expectedTotal)
                            }
                        } else {
                            detailTracks?.mapNotNull { parseSong(it.asJsonObjectOrNull) }?.let { allSongs.addAll(it) }
                        }
                    }
                    hasMore = false
                } else {
                    val pageSongs = songsArray.mapNotNull { parseSong(it.asJsonObjectOrNull) }
                    allSongs.addAll(pageSongs)
                    val expectedTotal = if (totalCount > 0) totalCount else allSongs.size
                    onProgress?.invoke(allSongs.size, expectedTotal)

                    if (pageSongs.size < limit) {
                        hasMore = false
                    } else {
                        offset += limit
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.e("AME_PLAYLIST_DEBUG", "getPlaylistTracks offset=$offset Exception", e)
                hasMore = false
            }
        }
        val expectedTotal = if (totalCount > 0) totalCount else allSongs.size
        onProgress?.invoke(allSongs.size, expectedTotal)
        AppLogger.i("AME_PLAYLIST_DEBUG", "getPlaylistTracks completed for playlistId=$playlistId with total ${allSongs.size} tracks")
        return NcmPlaylistDetailResult(parsedPlaylistMeta, allSongs)
    }

    /**
     * 全量循环分页拉取歌单曲目，带 10s 超时防护与实时 (fetched/total) 进度回调
     */
    suspend fun getPlaylistTracks(
        playlistId: Long,
        totalCount: Int = 0,
        onProgress: ((fetched: Int, total: Int) -> Unit)? = null
    ): List<PlayableMedia.Online> {
        return getPlaylistDetailAndTracks(playlistId, totalCount, onProgress).tracks
    }

    /**
     * 获取云端已喜欢的歌曲 ID 列表 (Netease API: /api/song/like/get 或 /likelist)
     * @return 成功返回 ID 集合（可能为空），失败返回 null
     */
    suspend fun getLikedSongIds(uid: Long = 0L): Set<String>? {
        val targetUid = if (uid > 0L) uid else (sessionManager?.getUserProfile()?.userId ?: 0L)
        if (isDirectMode) {
            val payload = buildJsonObject {
                if (targetUid > 0L) put("uid", targetUid)
                put("csrf_token", "")
            }.toString()
            try {
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_SONG_LIKE_GET,
                    NeteaseEndpoints.PATH_EAPI_SONG_LIKE_GET,
                    payload
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val code = json?.get("code")?.jsonPrimitive?.intOrNull ?: 0
                if (code == 200) {
                    val ids = json?.get("ids")?.jsonArray
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                        ?.toSet()
                        ?: emptySet()
                    AppLogger.i("AME_CLOUD_SYNC", "Direct EAPI getLikedSongIds uid=$targetUid count=${ids.size}")
                    return ids
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_CLOUD_SYNC", "Direct EAPI getLikedSongIds failed: ${e.message}")
            }
            try {
                val (body, _) = directClient.postWeapi(
                    client,
                    NeteaseEndpoints.URL_WEAPI_SONG_LIKE_GET,
                    payload
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val code = json?.get("code")?.jsonPrimitive?.intOrNull ?: 0
                if (code == 200) {
                    val ids = json?.get("ids")?.jsonArray
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                        ?.toSet()
                        ?: emptySet()
                    AppLogger.i("AME_CLOUD_SYNC", "Direct WEAPI getLikedSongIds uid=$targetUid count=${ids.size}")
                    return ids
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_CLOUD_SYNC", "Direct WEAPI getLikedSongIds failed: ${e.message}")
            }
        }
        return try {
            val response = client.get("$baseUrl/likelist") {
                if (targetUid > 0L) parameter("uid", targetUid)
                parameter("timestamp", System.currentTimeMillis())
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            val code = json?.get("code")?.jsonPrimitive?.intOrNull ?: 0
            if (code == 200) {
                val ids = json?.get("ids")?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    ?.toSet()
                    ?: emptySet()
                AppLogger.i("AME_CLOUD_SYNC", "getLikedSongIds uid=$targetUid count=${ids.size}")
                ids
            } else {
                AppLogger.w("AME_CLOUD_SYNC", "getLikedSongIds unexpected code=$code")
                null
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_CLOUD_SYNC", "getLikedSongIds failed for uid=$targetUid", e)
            null
        }
    }

    /**
     * 云端喜欢 / 取消喜欢歌曲 (Netease API: GET /like?id=xxx&like=true/false)
     */
    suspend fun likeSong(songId: String, like: Boolean): Boolean {
        if (isDirectMode) {
            try {
                val payload = buildJsonObject {
                    put("trackId", songId)
                    put("like", like)
                    put("time", 3)
                    put("csrf_token", "")
                }.toString()
                val (body, _) = directClient.postWeapi(
                    client,
                    NeteaseEndpoints.URL_WEAPI_SONG_LIKE,
                    payload
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val code = json?.get("code")?.jsonPrimitive?.intOrNull ?: 0
                AppLogger.i("AME_CLOUD_SYNC", "Direct likeSong songId=$songId, like=$like, code=$code")
                if (code == 200) return true
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.e("AME_CLOUD_SYNC", "Direct likeSong failed for id=$songId", e)
            }
        }
        return try {
            val response = client.get("$baseUrl/like") {
                parameter("id", songId)
                parameter("like", like)
                parameter("timestamp", System.currentTimeMillis())
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            val code = json?.get("code")?.jsonPrimitive?.intOrNull ?: 0
            AppLogger.i("AME_CLOUD_SYNC", "likeSong songId=$songId, like=$like, code=$code")
            code == 200
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_CLOUD_SYNC", "likeSong failed for id=$songId", e)
            false
        }
    }

    /**
     * 云端歌单添加 / 移除歌曲 (Netease API: GET /playlist/tracks?op=add/del&pid=xxx&tracks=xxx)
     */
    suspend fun updatePlaylistTracks(op: String, playlistId: Long, songId: String): Boolean {
        if (isDirectMode) {
            try {
                val payload = buildJsonObject {
                    put("op", op)
                    put("pid", playlistId)
                    put("trackIds", "[$songId]")
                    put("csrf_token", "")
                }.toString()
                val (body, _) = directClient.postWeapi(
                    client,
                    NeteaseEndpoints.URL_WEAPI_PLAYLIST_MANIPULATE,
                    payload
                )
                val json = Json.parseToJsonElement(body).asJsonObjectOrNull
                val code = json?.get("code")?.jsonPrimitive?.intOrNull ?: 0
                AppLogger.i("AME_CLOUD_SYNC", "Direct updatePlaylistTracks op=$op, playlistId=$playlistId, songId=$songId, code=$code")
                if (code == 200) return true
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.e("AME_CLOUD_SYNC", "Direct updatePlaylistTracks failed op=$op, pid=$playlistId, songId=$songId", e)
            }
        }
        return try {
            val response = client.get("$baseUrl/playlist/tracks") {
                parameter("op", op) // "add" or "del"
                parameter("pid", playlistId)
                parameter("tracks", songId)
                parameter("timestamp", System.currentTimeMillis())
            }
            val body = response.bodyAsText()
            val json = Json.parseToJsonElement(body).asJsonObjectOrNull
            val code = json?.get("code")?.jsonPrimitive?.intOrNull ?: 0
            AppLogger.i("AME_CLOUD_SYNC", "updatePlaylistTracks op=$op, playlistId=$playlistId, songId=$songId, code=$code")
            code == 200
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_CLOUD_SYNC", "updatePlaylistTracks failed op=$op, pid=$playlistId, songId=$songId", e)
            false
        }
    }

    /**
     * 更新云端歌单信息（名称、简介、标签）。
     */
    suspend fun updatePlaylistInfo(
        playlistId: Long,
        name: String,
        description: String,
        tags: List<String>
    ): Result<Unit> {
        val trimmedName = name.trim()
        if (trimmedName.isBlank()) {
            return Result.failure(IllegalArgumentException("歌单名称不能为空"))
        }
        val safeDesc = description.take(1000)
        val joinedTags = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(3).joinToString(";")
        if (sessionManager != null && !sessionManager.isLoggedIn()) {
            return Result.failure(IllegalStateException("请先登录网易云账号"))
        }

        return try {
            if (isDirectMode) {
                val csrf = extractCsrfToken()
                val namePayload = buildJsonObject {
                    put("id", playlistId)
                    put("name", trimmedName)
                    put("csrf_token", csrf)
                }.toString()
                val (nameBody, _) = directClient.postWeapi(
                    client,
                    withCsrfQuery(NeteaseEndpoints.URL_WEAPI_PLAYLIST_UPDATE_NAME, csrf),
                    namePayload
                )
                val nameJson = runCatching { Json.parseToJsonElement(nameBody).asJsonObjectOrNull }.getOrNull()
                val nameCode = nameJson?.get("code")?.jsonPrimitive?.intOrNull ?: -1
                if (nameCode != 200) {
                    return Result.failure(
                        IllegalStateException(extractApiErrorMessage(nameJson, "更新歌单名称失败"))
                    )
                }

                val descPayload = buildJsonObject {
                    put("id", playlistId)
                    put("desc", safeDesc)
                    put("csrf_token", csrf)
                }.toString()
                val (descBody, _) = directClient.postWeapi(
                    client,
                    withCsrfQuery(NeteaseEndpoints.URL_WEAPI_PLAYLIST_DESC_UPDATE, csrf),
                    descPayload
                )
                val descJson = runCatching { Json.parseToJsonElement(descBody).asJsonObjectOrNull }.getOrNull()
                val descCode = descJson?.get("code")?.jsonPrimitive?.intOrNull ?: -1
                if (descCode != 200) {
                    AppLogger.w("AME_CLOUD_SYNC", "Direct updatePlaylistInfo desc returned code=$descCode: $descBody")
                }

                val tagsPayload = buildJsonObject {
                    put("id", playlistId)
                    put("tags", joinedTags)
                    put("csrf_token", csrf)
                }.toString()
                val (tagsBody, _) = directClient.postWeapi(
                    client,
                    withCsrfQuery(NeteaseEndpoints.URL_WEAPI_PLAYLIST_TAGS_UPDATE, csrf),
                    tagsPayload
                )
                val tagsJson = runCatching { Json.parseToJsonElement(tagsBody).asJsonObjectOrNull }.getOrNull()
                val tagsCode = tagsJson?.get("code")?.jsonPrimitive?.intOrNull ?: -1
                if (tagsCode != 200) {
                    AppLogger.w("AME_CLOUD_SYNC", "Direct updatePlaylistInfo tags returned code=$tagsCode: $tagsBody")
                }

                AppLogger.i("AME_CLOUD_SYNC", "Direct updatePlaylistInfo success: id=$playlistId, name=$trimmedName")
                Result.success(Unit)
            } else {
                val response = client.get("$baseUrl/playlist/update") {
                    parameter("id", playlistId)
                    parameter("name", trimmedName)
                    parameter("desc", safeDesc)
                    parameter("tags", joinedTags)
                    parameter("timestamp", System.currentTimeMillis())
                }
                val body = response.bodyAsText()
                val json = runCatching { Json.parseToJsonElement(body).asJsonObjectOrNull }.getOrNull()
                val code = json?.get("code")?.jsonPrimitive?.intOrNull ?: -1
                if (code == 200) {
                    Result.success(Unit)
                } else {
                    Result.failure(IllegalStateException(extractApiErrorMessage(json, "更新歌单信息失败")))
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_CLOUD_SYNC", "updatePlaylistInfo failed id=$playlistId: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * 上传并更换云端歌单封面（直连走 NOS 三步上传，代理走 /playlist/cover/update）。
     */
    suspend fun uploadPlaylistCover(
        playlistId: Long,
        imageBytes: ByteArray,
        fileName: String = "playlist_cover.jpg"
    ): Result<String> {
        if (imageBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("封面图片数据为空"))
        }
        if (sessionManager != null && !sessionManager.isLoggedIn()) {
            return Result.failure(IllegalStateException("请先登录网易云账号"))
        }

        val safeFileName = fileName.ifBlank { "playlist_cover.jpg" }
        return try {
            if (isDirectMode) {
                val csrf = extractCsrfToken()
                val ext = safeFileName.substringAfterLast('.', "jpg").lowercase().ifBlank { "jpg" }

                val allocPayload = buildJsonObject {
                    put("bucket", NeteaseEndpoints.NOS_AVATAR_BUCKET)
                    put("ext", ext)
                    put("filename", safeFileName)
                    put("local", false)
                    put("nos_product", 0)
                    put("type", "other")
                    put("csrf_token", csrf)
                }.toString()
                val (allocBody, _) = directClient.postWeapi(
                    client,
                    withCsrfQuery(NeteaseEndpoints.URL_WEAPI_NOS_TOKEN_ALLOC, csrf),
                    allocPayload
                )
                val allocJson = runCatching { Json.parseToJsonElement(allocBody).asJsonObjectOrNull }.getOrNull()
                val (nosToken, objectKey, docId) = parseNosTokenAllocResponse(allocBody)
                    ?: return Result.failure(
                        IllegalStateException(extractApiErrorMessage(allocJson, "获取封面上传凭证失败"))
                    )

                val primaryNosUrl =
                    "${NeteaseEndpoints.HOST_NOS_UPLOAD}/${NeteaseEndpoints.NOS_AVATAR_BUCKET}/$objectKey?offset=0&complete=true&version=1.0"
                var uploadResp = client.post(primaryNosUrl) {
                    header("x-nos-token", nosToken)
                    setBody(ByteArrayContent(imageBytes, ContentType.Image.JPEG))
                }
                if (!uploadResp.status.isSuccess() && objectKey.contains("/")) {
                    val encodedKey = objectKey.replace("/", "%2F")
                    val fallbackNosUrl =
                        "${NeteaseEndpoints.HOST_NOS_UPLOAD}/${NeteaseEndpoints.NOS_AVATAR_BUCKET}/$encodedKey?offset=0&complete=true&version=1.0"
                    uploadResp = client.post(fallbackNosUrl) {
                        header("x-nos-token", nosToken)
                        setBody(ByteArrayContent(imageBytes, ContentType.Image.JPEG))
                    }
                }
                if (!uploadResp.status.isSuccess()) {
                    return Result.failure(
                        IllegalStateException("封面上传至网易云存储失败 (HTTP ${uploadResp.status.value})")
                    )
                }

                val bindPayload = buildJsonObject {
                    put("id", playlistId)
                    put("coverImgId", docId)
                    put("csrf_token", csrf)
                }.toString()
                val (bindBody, _) = directClient.postWeapi(
                    client,
                    withCsrfQuery(NeteaseEndpoints.URL_WEAPI_PLAYLIST_COVER_UPDATE, csrf),
                    bindPayload
                )
                val bindJson = runCatching { Json.parseToJsonElement(bindBody).asJsonObjectOrNull }.getOrNull()
                val bindCode = bindJson?.get("code")?.jsonPrimitive?.intOrNull ?: -1
                if (bindCode != 200) {
                    return Result.failure(
                        IllegalStateException(extractApiErrorMessage(bindJson, "绑定新歌单封面失败"))
                    )
                }
                val newUrl = bindJson?.get("url")?.jsonPrimitive?.contentOrNull
                    ?: bindJson?.get("data")?.asJsonObjectOrNull?.get("url")?.jsonPrimitive?.contentOrNull
                    ?: ""
                Result.success(newUrl)
            } else {
                val response = client.post("$baseUrl/playlist/cover/update") {
                    parameter("id", playlistId)
                    parameter("imgSize", 500)
                    parameter("timestamp", System.currentTimeMillis())
                    setBody(
                        MultiPartFormDataContent(
                            formData {
                                append(
                                    key = "imgFile",
                                    value = imageBytes,
                                    headers = Headers.build {
                                        append(HttpHeaders.ContentType, ContentType.Image.JPEG.toString())
                                        append(HttpHeaders.ContentDisposition, "filename=\"$safeFileName\"")
                                    }
                                )
                            }
                        )
                    )
                }
                val body = response.bodyAsText()
                val json = runCatching { Json.parseToJsonElement(body).asJsonObjectOrNull }.getOrNull()
                val code = json?.get("code")?.jsonPrimitive?.intOrNull
                    ?: json?.get("data")?.asJsonObjectOrNull?.get("code")?.jsonPrimitive?.intOrNull
                    ?: -1
                if (code != 200) {
                    return Result.failure(
                        IllegalStateException(extractApiErrorMessage(json, "上传歌单封面失败"))
                    )
                }
                val url = json?.get("data")?.asJsonObjectOrNull?.get("url")?.jsonPrimitive?.contentOrNull
                    ?: json?.get("url")?.jsonPrimitive?.contentOrNull
                    ?: ""
                Result.success(url)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_CLOUD_SYNC", "uploadPlaylistCover failed id=$playlistId: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * 切换云端歌单隐私状态（privacy=10 为隐私，0 为公开）。
     */
    suspend fun updatePlaylistPrivacy(playlistId: Long, isPrivate: Boolean): Result<Boolean> {
        if (sessionManager != null && !sessionManager.isLoggedIn()) {
            return Result.failure(IllegalStateException("请先登录网易云账号"))
        }
        val privacyValue = if (isPrivate) 10 else 0
        return try {
            if (isDirectMode) {
                val csrf = extractCsrfToken()
                val payload = buildJsonObject {
                    put("id", playlistId)
                    put("privacy", privacyValue)
                    put("csrf_token", csrf)
                }.toString()
                val eapiBody = runCatching {
                    directClient.postEapi(
                        client,
                        NeteaseEndpoints.URL_EAPI_PLAYLIST_PRIVACY,
                        NeteaseEndpoints.PATH_EAPI_PLAYLIST_PRIVACY,
                        payload
                    )
                }.getOrNull()
                val eapiJson = eapiBody?.let { runCatching { Json.parseToJsonElement(it).asJsonObjectOrNull }.getOrNull() }
                if (eapiJson?.get("code")?.jsonPrimitive?.intOrNull == 200) {
                    return Result.success(isPrivate)
                }

                val (weapiBody, _) = directClient.postWeapi(
                    client,
                    withCsrfQuery(NeteaseEndpoints.URL_WEAPI_PLAYLIST_PRIVACY, csrf),
                    payload
                )
                val weapiJson = runCatching { Json.parseToJsonElement(weapiBody).asJsonObjectOrNull }.getOrNull()
                val code = weapiJson?.get("code")?.jsonPrimitive?.intOrNull ?: -1
                if (code == 200) {
                    Result.success(isPrivate)
                } else {
                    Result.failure(IllegalStateException(extractApiErrorMessage(weapiJson, "切换隐私歌单状态失败")))
                }
            } else {
                val response = client.get("$baseUrl/playlist/privacy") {
                    parameter("id", playlistId)
                    parameter("privacy", privacyValue)
                    parameter("timestamp", System.currentTimeMillis())
                }
                val body = response.bodyAsText()
                val json = runCatching { Json.parseToJsonElement(body).asJsonObjectOrNull }.getOrNull()
                val code = json?.get("code")?.jsonPrimitive?.intOrNull ?: -1
                if (code == 200) {
                    Result.success(isPrivate)
                } else {
                    Result.failure(IllegalStateException(extractApiErrorMessage(json, "切换隐私歌单状态失败")))
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_CLOUD_SYNC", "updatePlaylistPrivacy failed id=$playlistId: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * 更新云端歌单内歌曲顺序。
     */
    suspend fun updatePlaylistTrackOrder(playlistId: Long, trackIds: List<Long>): Result<Unit> {
        if (trackIds.isEmpty()) return Result.success(Unit)
        if (sessionManager != null && !sessionManager.isLoggedIn()) {
            return Result.failure(IllegalStateException("请先登录网易云账号"))
        }
        val idsJson = trackIds.joinToString(prefix = "[", postfix = "]")
        return try {
            if (isDirectMode) {
                val csrf = extractCsrfToken()
                val payload = buildJsonObject {
                    put("pid", playlistId)
                    put("trackIds", idsJson)
                    put("op", "update")
                    put("csrf_token", csrf)
                }.toString()
                val eapiBody = runCatching {
                    directClient.postEapi(
                        client,
                        NeteaseEndpoints.URL_EAPI_SONG_ORDER_UPDATE,
                        NeteaseEndpoints.PATH_EAPI_SONG_ORDER_UPDATE,
                        payload
                    )
                }.getOrNull()
                val eapiJson = eapiBody?.let { runCatching { Json.parseToJsonElement(it).asJsonObjectOrNull }.getOrNull() }
                if (eapiJson?.get("code")?.jsonPrimitive?.intOrNull == 200) {
                    return Result.success(Unit)
                }

                val (weapiBody, _) = directClient.postWeapi(
                    client,
                    withCsrfQuery(NeteaseEndpoints.URL_WEAPI_SONG_ORDER_UPDATE, csrf),
                    payload
                )
                val weapiJson = runCatching { Json.parseToJsonElement(weapiBody).asJsonObjectOrNull }.getOrNull()
                val code = weapiJson?.get("code")?.jsonPrimitive?.intOrNull ?: -1
                if (code == 200) {
                    Result.success(Unit)
                } else {
                    Result.failure(IllegalStateException(extractApiErrorMessage(weapiJson, "同步歌曲排序失败")))
                }
            } else {
                val response = client.get("$baseUrl/song/order/update") {
                    parameter("pid", playlistId)
                    parameter("ids", idsJson)
                    parameter("timestamp", System.currentTimeMillis())
                }
                val body = response.bodyAsText()
                val json = runCatching { Json.parseToJsonElement(body).asJsonObjectOrNull }.getOrNull()
                val code = json?.get("code")?.jsonPrimitive?.intOrNull ?: -1
                if (code == 200) {
                    Result.success(Unit)
                } else {
                    Result.failure(IllegalStateException(extractApiErrorMessage(json, "同步歌曲排序失败")))
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_CLOUD_SYNC", "updatePlaylistTrackOrder failed id=$playlistId: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * 更新云端歌单列表排序（创建的歌单 / 收藏的歌单）。
     */
    suspend fun updatePlaylistOrder(playlistIds: List<Long>): Result<Unit> {
        val validIds = playlistIds.filter { it > 0L }.distinct()
        if (validIds.size < 2) return Result.success(Unit)
        if (sessionManager != null && !sessionManager.isLoggedIn()) {
            return Result.failure(IllegalStateException("请先登录网易云账号"))
        }
        val idsJson = validIds.joinToString(prefix = "[", postfix = "]")
        return try {
            if (isDirectMode) {
                val csrf = extractCsrfToken()
                val payload = buildJsonObject {
                    put("ids", idsJson)
                    put("csrf_token", csrf)
                }.toString()
                val eapiBody = runCatching {
                    directClient.postEapi(
                        client,
                        NeteaseEndpoints.URL_EAPI_PLAYLIST_ORDER_UPDATE,
                        NeteaseEndpoints.PATH_EAPI_PLAYLIST_ORDER_UPDATE,
                        payload
                    )
                }.getOrNull()
                val eapiJson = eapiBody?.let { runCatching { Json.parseToJsonElement(it).asJsonObjectOrNull }.getOrNull() }
                if (eapiJson?.get("code")?.jsonPrimitive?.intOrNull == 200) {
                    return Result.success(Unit)
                }

                val (weapiBody, _) = directClient.postWeapi(
                    client,
                    withCsrfQuery(NeteaseEndpoints.URL_WEAPI_PLAYLIST_ORDER_UPDATE, csrf),
                    payload
                )
                val weapiJson = runCatching { Json.parseToJsonElement(weapiBody).asJsonObjectOrNull }.getOrNull()
                val code = weapiJson?.get("code")?.jsonPrimitive?.intOrNull ?: -1
                if (code == 200) {
                    Result.success(Unit)
                } else {
                    Result.failure(IllegalStateException(extractApiErrorMessage(weapiJson, "同步歌单排序失败")))
                }
            } else {
                val response = client.get("$baseUrl/playlist/order/update") {
                    parameter("ids", idsJson)
                    parameter("timestamp", System.currentTimeMillis())
                }
                val body = response.bodyAsText()
                val json = runCatching { Json.parseToJsonElement(body).asJsonObjectOrNull }.getOrNull()
                val code = json?.get("code")?.jsonPrimitive?.intOrNull ?: -1
                if (code == 200) {
                    Result.success(Unit)
                } else {
                    Result.failure(IllegalStateException(extractApiErrorMessage(json, "同步歌单排序失败")))
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_CLOUD_SYNC", "updatePlaylistOrder failed count=${validIds.size}: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * 听歌识曲：将客户端本地生成的音频指纹直接 POST 至网易云官方匹配接口（无需登录、无需代理）。
     *
     * @param rawData Base64 编码的压缩加密声纹字符串
     * @param durationSec 匹配服务端合法时长桶（2 / 3 / 4 / 6 / 9 / 12 / 15）
     * @param sessionId 会话标识（默认随机 UUID）
     * @param times 请求序号
     */
    suspend fun recognizeAudio(
        rawData: String,
        durationSec: Int,
        sessionId: String = java.util.UUID.randomUUID().toString(),
        times: Int = 2
    ): Akari.NCM.player.core.recognition.AudioMatchApiResult {
        val safeDuration = durationSec.coerceIn(2, 15)
        val encodedForm = buildString {
            append("sessionId=").append(java.net.URLEncoder.encode(sessionId, "UTF-8"))
            append("&algorithmCode=shazam_v2")
            append("&duration=").append(safeDuration)
            append("&rawdata=").append(java.net.URLEncoder.encode(rawData, "UTF-8"))
            append("&times=").append(times)
            append("&decrypt=1")
        }
        return try {
            val response = client.post(NeteaseEndpoints.URL_AUDIO_MATCH) {
                header("Accept", "*/*")
                header("Accept-Language", "zh-CN,zh-TW;q=0.9,zh;q=0.8")
                header("Cache-Control", "no-cache")
                header("Pragma", "no-cache")
                header("Origin", "chrome-extension://pgphbbekcgpfaekhcbjamjjkegcclhhd")
                header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
                )
                contentType(ContentType.Application.FormUrlEncoded.withCharset(Charsets.UTF_8))
                setBody(encodedForm)
            }
            val statusCode = response.status.value
            val body = response.bodyAsText()
            val parsed = parseAudioMatchResponse(body, statusCode)
            AppLogger.i(
                "AME_AUDIO_MATCH",
                "audio/match http=$statusCode code=${parsed.apiCode} duration=${safeDuration}s times=$times matches=${parsed.matches.size} msg=${parsed.message.orEmpty()}"
            )

            // 补全缺失的封面 URL（部分 audio/match 响应不含完整专辑封面）
            val enrichedMatches = if (parsed.matches.any { it.song.coverUrl.isNullOrBlank() }) {
                val missingIds = parsed.matches
                    .filter { it.song.coverUrl.isNullOrBlank() }
                    .map { it.song.id }
                    .distinct()
                val detailsMap = runCatching { getSongDetails(missingIds) }
                    .getOrDefault(emptyList())
                    .associateBy { it.id }
                parsed.matches.map { match ->
                    val detail = detailsMap[match.song.id]
                    if (detail != null) {
                        match.copy(
                            song = match.song.copy(
                                coverUrl = detail.coverUrl ?: match.song.coverUrl,
                                album = detail.album.ifBlank { match.song.album },
                                albumId = if (detail.albumId != 0L) detail.albumId else match.song.albumId,
                                durationMs = if (detail.durationMs > 0L) detail.durationMs else match.song.durationMs,
                                transName = detail.transName ?: match.song.transName,
                                alias = detail.alias ?: match.song.alias
                            )
                        )
                    } else {
                        match
                    }
                }
            } else {
                parsed.matches
            }
            parsed.copy(matches = enrichedMatches)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e("AME_AUDIO_MATCH", "audio/match request failed (duration=${safeDuration}s)", e)
            Akari.NCM.player.core.recognition.AudioMatchApiResult(
                matches = emptyList(),
                httpStatus = -1,
                apiCode = -1,
                message = e.message ?: "网络请求失败"
            )
        }
    }

    internal fun parseAudioMatchResponse(
        body: String,
        httpStatus: Int
    ): Akari.NCM.player.core.recognition.AudioMatchApiResult {
        return try {
            val root = Json.parseToJsonElement(body).asJsonObjectOrNull
                ?: return Akari.NCM.player.core.recognition.AudioMatchApiResult(
                    httpStatus = httpStatus,
                    apiCode = -1,
                    message = "响应格式异常 (HTTP $httpStatus)"
                )
            val code = root["code"]?.jsonPrimitive?.intOrNull ?: httpStatus
            val msg = root["message"]?.jsonPrimitive?.contentOrNull
                ?: root["msg"]?.jsonPrimitive?.contentOrNull
            val resultArray = root["data"]?.asJsonObjectOrNull?.get("result")?.asJsonArrayOrNull
                ?: emptyList()
            val matches = resultArray.mapNotNull { el ->
                val obj = el.asJsonObjectOrNull ?: return@mapNotNull null
                val songObj = obj["song"]?.asJsonObjectOrNull ?: return@mapNotNull null
                val parsedSong = parseSong(songObj) ?: return@mapNotNull null
                val normalizedSong = parsedSong.coverUrl
                    ?.takeIf { it.startsWith("http://") }
                    ?.let { parsedSong.copy(coverUrl = it.replaceFirst("http://", "https://")) }
                    ?: parsedSong
                val startTimeMs = obj["startTime"]?.jsonPrimitive?.longOrNull ?: 0L
                val score = obj["score"]?.jsonPrimitive?.doubleOrNull
                Akari.NCM.player.core.recognition.RecognizedSongMatch(
                    song = normalizedSong,
                    startTimeMs = startTimeMs,
                    score = score
                )
            }
            Akari.NCM.player.core.recognition.AudioMatchApiResult(
                matches = matches,
                httpStatus = httpStatus,
                apiCode = code,
                message = msg
            )
        } catch (e: Exception) {
            AppLogger.w("AME_AUDIO_MATCH", "parseAudioMatchResponse failed: ${e.message}")
            Akari.NCM.player.core.recognition.AudioMatchApiResult(
                httpStatus = httpStatus,
                apiCode = -1,
                message = "解析识别结果失败: ${e.message}"
            )
        }
    }


    // ── MV 详情 / 直链 / 相似 MV / 动态封面 ───────────────────────────────────

    suspend fun getMvDetail(mvId: Long): MvDetail? {
        if (mvId <= 0L) return null
        if (isDirectMode) {
            try {
                val payload = buildJsonObject {
                    put("id", mvId)
                }.toString()
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_MV_DETAIL,
                    NeteaseEndpoints.PATH_EAPI_MV_DETAIL,
                    payload
                )
                parseMvDetailJson(Json.parseToJsonElement(body).asJsonObjectOrNull)?.let { return it }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_MV", "Direct EAPI getMvDetail failed: ${e.message}")
            }

            try {
                val payload = buildJsonObject {
                    put("id", mvId)
                    put("csrf_token", "")
                }.toString()
                val (body, _) = directClient.postWeapi(
                    client,
                    NeteaseEndpoints.URL_WEAPI_MV_DETAIL,
                    payload
                )
                parseMvDetailJson(Json.parseToJsonElement(body).asJsonObjectOrNull)?.let { return it }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_MV", "Direct WEAPI getMvDetail failed: ${e.message}")
            }
        }

        return try {
            val response = client.get("$baseUrl/mv/detail") {
                parameter("mvid", mvId)
            }
            val body = response.bodyAsText()
            parseMvDetailJson(Json.parseToJsonElement(body).asJsonObjectOrNull)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.w("AME_MV", "Fallback getMvDetail failed: ${e.message}")
            null
        }
    }

    suspend fun getMvUrl(mvId: Long, resolution: Int = MvResolution.P1080.value): MvStreamUrl? {
        if (mvId <= 0L) return null
        if (isDirectMode) {
            try {
                val payload = buildJsonObject {
                    put("id", mvId)
                    put("r", resolution)
                }.toString()
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_MV_URL,
                    NeteaseEndpoints.PATH_EAPI_MV_URL,
                    payload
                )
                parseMvUrlJson(mvId, resolution, Json.parseToJsonElement(body).asJsonObjectOrNull)?.let { return it }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_MV", "Direct EAPI getMvUrl failed: ${e.message}")
            }

            try {
                val payload = buildJsonObject {
                    put("id", mvId)
                    put("r", resolution)
                    put("csrf_token", "")
                }.toString()
                val (body, _) = directClient.postWeapi(
                    client,
                    NeteaseEndpoints.URL_WEAPI_MV_URL,
                    payload
                )
                parseMvUrlJson(mvId, resolution, Json.parseToJsonElement(body).asJsonObjectOrNull)?.let { return it }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_MV", "Direct WEAPI getMvUrl failed: ${e.message}")
            }
        }

        return try {
            val response = client.get("$baseUrl/mv/url") {
                parameter("id", mvId)
                parameter("r", resolution)
            }
            val body = response.bodyAsText()
            parseMvUrlJson(mvId, resolution, Json.parseToJsonElement(body).asJsonObjectOrNull)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.w("AME_MV", "Fallback getMvUrl failed: ${e.message}")
            null
        }
    }

    suspend fun getSimiMvs(mvId: Long): List<MvDetail> {
        if (mvId <= 0L) return emptyList()
        if (isDirectMode) {
            try {
                val payload = buildJsonObject {
                    put("mvid", mvId)
                }.toString()
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_SIMI_MV,
                    NeteaseEndpoints.PATH_EAPI_SIMI_MV,
                    payload
                )
                val parsed = parseSimiMvsJson(Json.parseToJsonElement(body).asJsonObjectOrNull)
                if (parsed.isNotEmpty()) return parsed
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_MV", "Direct EAPI getSimiMvs failed: ${e.message}")
            }

            try {
                val payload = buildJsonObject {
                    put("mvid", mvId)
                    put("csrf_token", "")
                }.toString()
                val (body, _) = directClient.postWeapi(
                    client,
                    NeteaseEndpoints.URL_WEAPI_SIMI_MV,
                    payload
                )
                val parsed = parseSimiMvsJson(Json.parseToJsonElement(body).asJsonObjectOrNull)
                if (parsed.isNotEmpty()) return parsed
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppLogger.w("AME_MV", "Direct WEAPI getSimiMvs failed: ${e.message}")
            }
        }

        return try {
            val response = client.get("$baseUrl/simi/mv") {
                parameter("mvid", mvId)
            }
            val body = response.bodyAsText()
            parseSimiMvsJson(Json.parseToJsonElement(body).asJsonObjectOrNull)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            emptyList()
        }
    }

    suspend fun getSongDynamicCover(songId: String): SongDynamicCover? {
        if (songId.isBlank()) return null
        songDynamicCoverCache[songId]?.let { return it.value }

        var result: SongDynamicCover? = null
        if (isDirectMode) {
            try {
                val payload = buildJsonObject {
                    put("songId", songId)
                }.toString()
                val body = directClient.postEapi(
                    client,
                    NeteaseEndpoints.URL_EAPI_SONG_DYNAMIC_COVER,
                    NeteaseEndpoints.PATH_EAPI_SONG_DYNAMIC_COVER,
                    payload
                )
                result = parseSongDynamicCoverJson(songId, Json.parseToJsonElement(body).asJsonObjectOrNull)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }

            if (result == null) {
                try {
                    val payload = buildJsonObject {
                        put("songId", songId)
                        put("csrf_token", "")
                    }.toString()
                    val (body, _) = directClient.postWeapi(
                        client,
                        NeteaseEndpoints.URL_WEAPI_SONG_DYNAMIC_COVER,
                        payload
                    )
                    result = parseSongDynamicCoverJson(songId, Json.parseToJsonElement(body).asJsonObjectOrNull)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                }
            }
        }

        if (result == null) {
            result = try {
                val response = client.get("$baseUrl/song/dynamic/cover") {
                    parameter("id", songId)
                }
                val body = response.bodyAsText()
                parseSongDynamicCoverJson(songId, Json.parseToJsonElement(body).asJsonObjectOrNull)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                null
            }
        }

        if (songDynamicCoverCache.size > 1000) songDynamicCoverCache.clear()
        songDynamicCoverCache[songId] = OptionalDynamicCover(result)
        return result
    }

    /**
     * 针对历史本地歌单缓存中 mvId == 0L 的在线曲目，按需通过 song/detail 补查一次并做内存缓存。
     */
    suspend fun resolveMvIdForSong(songId: String): Long {
        if (songId.isBlank()) return 0L
        songMvIdCache[songId]?.let { return it }
        val details = runCatching { getSongDetails(listOf(songId)) }.getOrDefault(emptyList())
        val resolved = details.firstOrNull()?.mvId ?: 0L
        if (songMvIdCache.size > 4000) songMvIdCache.clear()
        songMvIdCache[songId] = resolved
        return resolved
    }

    internal fun parseMvDetailJson(json: JsonObject?): MvDetail? {
        if (json == null) return null
        val data = json["data"]?.asJsonObjectOrNull ?: json
        val id = data["id"]?.jsonPrimitive?.longOrNull ?: return null
        if (id <= 0L) return null
        val name = data["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val artistName = data["artistName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: data["artists"]?.asJsonArrayOrNull
                ?.mapNotNull { it.asJsonObjectOrNull?.get("name")?.jsonPrimitive?.contentOrNull }
                ?.filter { it.isNotBlank() }
                ?.joinToString("/")
            ?: ""
        val artistId = data["artistId"]?.jsonPrimitive?.longOrNull
            ?: data["artists"]?.asJsonArrayOrNull?.firstOrNull()?.asJsonObjectOrNull?.get("id")?.jsonPrimitive?.longOrNull
            ?: 0L
        val coverUrl = data["cover"]?.jsonPrimitive?.contentOrNull
            ?: data["imgurl"]?.jsonPrimitive?.contentOrNull
            ?: data["imgurl16v9"]?.jsonPrimitive?.contentOrNull
        val durationMs = data["duration"]?.jsonPrimitive?.longOrNull ?: 0L
        val playCount = data["playCount"]?.jsonPrimitive?.longOrNull ?: 0L
        val publishTime = data["publishTime"]?.jsonPrimitive?.contentOrNull ?: ""
        val description = data["desc"]?.jsonPrimitive?.contentOrNull
            ?: data["briefDesc"]?.jsonPrimitive?.contentOrNull
            ?: ""

        val brList = buildList {
            data["brs"]?.asJsonArrayOrNull?.forEach { el ->
                val br = el.asJsonObjectOrNull?.get("br")?.jsonPrimitive?.intOrNull
                if (br != null && br > 0) add(br)
            }
            data["brs"]?.asJsonObjectOrNull?.keys?.forEach { key ->
                val br = key.toIntOrNull()
                if (br != null && br > 0) add(br)
            }
        }.distinct().sortedDescending()

        return MvDetail(
            id = id,
            name = name,
            artistName = artistName,
            artistId = artistId,
            coverUrl = coverUrl,
            durationMs = durationMs,
            playCount = playCount,
            publishTime = publishTime,
            description = description,
            availableResolutions = brList
        )
    }

    internal fun parseMvUrlJson(mvId: Long, fallbackBr: Int, json: JsonObject?): MvStreamUrl? {
        if (json == null) return null
        val data = json["data"]?.asJsonObjectOrNull ?: json
        val url = data["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (url.isBlank()) return null
        val resolvedId = data["id"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L } ?: mvId
        val resolution = data["r"]?.jsonPrimitive?.intOrNull?.takeIf { it > 0 } ?: fallbackBr
        val sizeBytes = data["size"]?.jsonPrimitive?.longOrNull ?: 0L
        val fee = data["fee"]?.jsonPrimitive?.intOrNull ?: 0
        return MvStreamUrl(
            mvId = resolvedId,
            url = url,
            resolution = resolution,
            sizeBytes = sizeBytes,
            fee = fee
        )
    }

    internal fun parseSimiMvsJson(json: JsonObject?): List<MvDetail> {
        if (json == null) return emptyList()
        val mvs = json["mvs"]?.asJsonArrayOrNull ?: return emptyList()
        return mvs.mapNotNull { el ->
            parseMvDetailJson(el.asJsonObjectOrNull)
        }
    }

    internal fun parseSongDynamicCoverJson(songId: String, json: JsonObject?): SongDynamicCover? {
        if (json == null) return null
        val data = json["data"]?.asJsonObjectOrNull ?: return null
        val url = data["videoPlayUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: data["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: return null
        val durationMs = data["duration"]?.jsonPrimitive?.longOrNull ?: 0L
        return SongDynamicCover(
            songId = songId,
            videoUrl = url,
            durationMs = durationMs
        )
    }

    private fun parseSong(json: JsonObject?, matchedLyric: String? = null): PlayableMedia.Online? {
        if (json == null) return null
        return try {
            val id = json["id"]?.jsonPrimitive?.longOrNull ?: return null
            val name = json["name"]?.jsonPrimitive?.contentOrNull ?: ""
            val rawArtistsArray = json["ar"]?.asJsonArrayOrNull ?: json["artists"]?.asJsonArrayOrNull
            val artistsList = rawArtistsArray?.mapNotNull { el ->
                val obj = el.asJsonObjectOrNull ?: return@mapNotNull null
                val artistName = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val artistId = obj["id"]?.jsonPrimitive?.longOrNull ?: 0L
                NcmArtistBrief(id = artistId, name = artistName)
            } ?: emptyList()
            val artists = artistsList.joinToString("/") { it.name }

            val albumObj = json["al"]?.asJsonObjectOrNull ?: json["album"]?.asJsonObjectOrNull
            val albumId = albumObj?.get("id")?.jsonPrimitive?.longOrNull ?: 0L
            val albumName = albumObj?.get("name")?.jsonPrimitive?.contentOrNull ?: ""
            val picUrl = albumObj?.get("picUrl")?.jsonPrimitive?.contentOrNull

            val alias = json["alia"]?.asJsonArrayOrNull?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.firstOrNull { it.isNotBlank() }
                ?: json["alias"]?.asJsonArrayOrNull?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.firstOrNull { it.isNotBlank() }
            val transName = json["tns"]?.asJsonArrayOrNull?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.firstOrNull { it.isNotBlank() }
                ?: json["transNames"]?.asJsonArrayOrNull?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.firstOrNull { it.isNotBlank() }

            // 机会缓存歌曲详情中携带的分音质 vd（l/m/h/sq/hr），供 Tier 1 零额外请求复用
            val vds = HashMap<String, Double>(5)
            for (f in listOf("l", "m", "h", "sq", "hr")) {
                val vdVal = json[f]?.asJsonObjectOrNull?.get("vd")?.jsonPrimitive?.doubleOrNull
                if (vdVal != null && !vdVal.isNaN() && !vdVal.isInfinite()) {
                    vds[f] = vdVal
                }
            }
            if (vds.isNotEmpty()) {
                if (songDetailVdCache.size > 4000) {
                    songDetailVdCache.clear()
                }
                songDetailVdCache[id.toString()] = vds
            }

            val mvId = json["mv"]?.jsonPrimitive?.longOrNull
                ?: json["mvid"]?.jsonPrimitive?.longOrNull
                ?: 0L
            if (mvId > 0L) {
                if (songMvIdCache.size > 4000) songMvIdCache.clear()
                songMvIdCache[id.toString()] = mvId
            }

            PlayableMedia.Online(
                id = id.toString(),
                title = name,
                artist = artists,
                album = albumName,
                coverUrl = picUrl,
                durationMs = json["dt"]?.jsonPrimitive?.longOrNull
                    ?: json["duration"]?.jsonPrimitive?.longOrNull ?: 0L,
                fee = json["fee"]?.jsonPrimitive?.intOrNull ?: 0,
                alias = alias,
                transName = transName,
                matchedLyric = matchedLyric,
                albumId = albumId,
                artistsList = artistsList,
                mvId = mvId
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseAlbum(json: JsonObject?): NcmAlbum? {
        if (json == null) return null
        return try {
            val id = json["id"]?.jsonPrimitive?.longOrNull ?: return null
            val name = json["name"]?.jsonPrimitive?.contentOrNull ?: return null
            val artistName = json["artist"]?.asJsonObjectOrNull?.get("name")?.jsonPrimitive?.contentOrNull
                ?: json["artists"]?.asJsonArrayOrNull?.firstOrNull()?.asJsonObjectOrNull?.get("name")?.jsonPrimitive?.contentOrNull
                ?: ""
            val picUrl = json["picUrl"]?.jsonPrimitive?.contentOrNull
            val size = json["size"]?.jsonPrimitive?.intOrNull ?: 0
            val publishTime = json["publishTime"]?.jsonPrimitive?.longOrNull ?: 0L
            val transNames = json["transNames"]?.asJsonArrayOrNull?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
            val alias = json["alias"]?.asJsonArrayOrNull?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()

            NcmAlbum(
                id = id,
                name = name,
                artistName = artistName,
                picUrl = picUrl,
                songCount = size,
                publishTimeMs = publishTime,
                transNames = transNames,
                alias = alias
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseArtist(json: JsonObject?): NcmArtist? {
        if (json == null) return null
        return try {
            val id = json["id"]?.jsonPrimitive?.longOrNull ?: return null
            val name = json["name"]?.jsonPrimitive?.contentOrNull ?: return null
            val picUrl = json["picUrl"]?.jsonPrimitive?.contentOrNull
                ?: json["img1v1Url"]?.jsonPrimitive?.contentOrNull
            val albumCount = json["albumSize"]?.jsonPrimitive?.intOrNull ?: 0
            val songCount = json["musicSize"]?.jsonPrimitive?.intOrNull ?: 0
            val alias = json["alias"]?.asJsonArrayOrNull?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
            val trans = json["trans"]?.jsonPrimitive?.contentOrNull
                ?: json["transNames"]?.asJsonArrayOrNull?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }

            NcmArtist(
                id = id,
                name = name,
                picUrl = picUrl,
                albumCount = albumCount,
                songCount = songCount,
                alias = alias,
                trans = trans
            )
        } catch (_: Exception) {
            null
        }
    }
}