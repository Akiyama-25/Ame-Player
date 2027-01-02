package Akari.NCM.player.core.wiki

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

internal data class ParsedSongWikiSummary(
    val genres: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val language: String? = null,
    val bpm: Int? = null,
    val awards: List<String> = emptyList(),
    val awardTotalText: String? = null,
    val appearances: List<String> = emptyList(),
    val musicMemory: SongMusicMemory? = null,
    val similarSongs: List<SongWikiSimilarSong> = emptyList(),
    val relatedPlaylists: List<SongWikiRelatedPlaylist> = emptyList()
)

internal data class ParsedSongExtraDetail(
    val albumName: String? = null,
    val coverUrl: String? = null,
    val publishTimeMs: Long? = null,
    val albumCompany: String? = null
)

/**
 * Pure Kotlin parser for NetEase Song Encyclopedia (/weapi/song/play/about/block/page),
 * Creators (/weapi/song/creators), Chorus (/eapi/song/chorus), and Song Detail extras.
 */
internal object SongWikiParser {
    private const val BLOCK_BASIC = "SONG_PLAY_ABOUT_SONG_BASIC"
    private const val BLOCK_MEMORY = "SONG_PLAY_ABOUT_MUSIC_MEMORY"
    private const val BLOCK_SIMILAR_SONG = "SONG_PLAY_ABOUT_SIMILAR_SONG"
    private const val BLOCK_RELATED_PLAYLIST = "SONG_PLAY_ABOUT_RELATED_PLAYLIST"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val JsonElement?.objOrNull: JsonObject? get() = this as? JsonObject
    private val JsonElement?.arrOrNull: JsonArray? get() = this as? JsonArray
    private fun JsonObject.str(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * Parses `/weapi/song/play/about/block/page`.
     * Returns null when HTTP/JSON succeeded (code == 200) but no wiki basic block exists.
     * Throws IllegalStateException when code != 200 or JSON is malformed.
     */
    fun parseWikiBlockPage(raw: String): ParsedSongWikiSummary? {
        val root = json.parseToJsonElement(raw).objOrNull
            ?: throw IllegalStateException("歌曲百科响应格式无效")
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 200) {
            val msg = root.str("message") ?: root.str("msg") ?: "获取歌曲百科失败 (code=$code)"
            throw IllegalStateException(msg)
        }
        val blocks = root["data"].objOrNull?.get("blocks").arrOrNull ?: return null

        val basicBlock = blocks.firstOrNull { it.objOrNull?.str("code") == BLOCK_BASIC }.objOrNull
        val memoryBlock = blocks.firstOrNull { it.objOrNull?.str("code") == BLOCK_MEMORY }.objOrNull
        val similarBlock = blocks.firstOrNull { it.objOrNull?.str("code") == BLOCK_SIMILAR_SONG }.objOrNull
        val playlistBlock = blocks.firstOrNull { it.objOrNull?.str("code") == BLOCK_RELATED_PLAYLIST }.objOrNull

        if (basicBlock == null && memoryBlock == null && similarBlock == null && playlistBlock == null) {
            return null
        }

        val basicCreatives = basicBlock?.get("creatives").arrOrNull
        val genres = extractResourceTitles(basicCreatives, "songTag")
        val tags = extractResourceTitles(basicCreatives, "songBizTag")
        val language = extractFirstTextLink(basicCreatives, "language")
        val bpm = extractFirstTextLink(basicCreatives, "bpm")?.toIntOrNull()?.takeIf { it > 0 }
        val (awards, awardTotalText) = extractAwards(basicCreatives)
        val appearances = extractResourceTitles(basicCreatives, "entertainment")
        val memory = parseMusicMemory(memoryBlock)
        val similarSongs = parseSimilarSongs(similarBlock)
        val relatedPlaylists = parseRelatedPlaylists(playlistBlock)

        val hasAnyInfo = genres.isNotEmpty() || tags.isNotEmpty() || language != null || bpm != null ||
            awards.isNotEmpty() || appearances.isNotEmpty() || memory?.hasContent == true ||
            similarSongs.isNotEmpty() || relatedPlaylists.isNotEmpty()
        if (!hasAnyInfo && basicBlock == null) return null

        return ParsedSongWikiSummary(
            genres = genres,
            tags = tags,
            language = language,
            bpm = bpm,
            awards = awards,
            awardTotalText = awardTotalText,
            appearances = appearances,
            musicMemory = memory?.takeIf { it.hasContent },
            similarSongs = similarSongs,
            relatedPlaylists = relatedPlaylists
        )
    }

    fun parseCreators(raw: String): List<SongWikiCreatorRole> {
        val root = runCatching { json.parseToJsonElement(raw).objOrNull }.getOrNull() ?: return emptyList()
        if (root["code"]?.jsonPrimitive?.intOrNull != 200) return emptyList()
        val roles = root["data"].objOrNull?.get("songCreatorsRoleVos").arrOrNull ?: return emptyList()
        return roles.mapNotNull { el ->
            val roleObj = el.objOrNull ?: return@mapNotNull null
            val roleName = roleObj.str("roleName") ?: return@mapNotNull null
            val metas = roleObj["creatorMetaVOS"].arrOrNull ?: return@mapNotNull null
            val names = metas.mapNotNull { m ->
                val obj = m.objOrNull ?: return@mapNotNull null
                obj.str("artistName") ?: obj.str("name")
            }.distinct()
            if (names.isEmpty()) null else SongWikiCreatorRole(roleName = roleName, names = names)
        }
    }

    fun parseChorus(raw: String): Pair<Long, Long>? {
        val root = runCatching { json.parseToJsonElement(raw).objOrNull }.getOrNull() ?: return null
        if (root["code"]?.jsonPrimitive?.intOrNull != 200) return null
        val item = root["chorus"].arrOrNull?.firstOrNull().objOrNull ?: return null
        val start = item["startTime"]?.jsonPrimitive?.longOrNull ?: return null
        val end = item["endTime"]?.jsonPrimitive?.longOrNull ?: return null
        return if (start >= 0L && end > start) start to end else null
    }

    fun parseSongExtraDetail(raw: String): ParsedSongExtraDetail? {
        val root = runCatching { json.parseToJsonElement(raw).objOrNull }.getOrNull() ?: return null
        if (root["code"]?.jsonPrimitive?.intOrNull != 200) return null
        val song = root["songs"].arrOrNull?.firstOrNull().objOrNull ?: return null
        val album = song["al"].objOrNull ?: song["album"].objOrNull
        val publishTime = song["publishTime"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }
            ?: album?.get("publishTime")?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }
        return ParsedSongExtraDetail(
            albumName = album?.str("name"),
            coverUrl = album?.str("picUrl")?.replace("http://", "https://"),
            publishTimeMs = publishTime,
            albumCompany = album?.str("company")
        )
    }

    private fun extractResourceTitles(creatives: JsonArray?, creativeType: String): List<String> {
        if (creatives == null) return emptyList()
        val out = LinkedHashSet<String>()
        for (el in creatives) {
            val obj = el.objOrNull ?: continue
            if (obj.str("creativeType") != creativeType) continue
            obj["resources"].arrOrNull?.forEach { resEl ->
                val title = resEl.objOrNull?.get("uiElement").objOrNull
                    ?.get("mainTitle").objOrNull?.str("title")
                if (!title.isNullOrBlank()) out.add(title)
            }
            // Fallback: some songs place values directly in creative.uiElement.textLinks
            if (out.isEmpty()) {
                obj["uiElement"].objOrNull?.get("textLinks").arrOrNull?.forEach { linkEl ->
                    val text = linkEl.objOrNull?.str("text")
                    if (!text.isNullOrBlank()) out.add(text)
                }
            }
        }
        return out.toList()
    }

    private fun extractFirstTextLink(creatives: JsonArray?, creativeType: String): String? {
        if (creatives == null) return null
        for (el in creatives) {
            val obj = el.objOrNull ?: continue
            if (obj.str("creativeType") != creativeType) continue
            val directLink = obj["uiElement"].objOrNull?.get("textLinks").arrOrNull
                ?.firstOrNull().objOrNull?.str("text")
            if (directLink != null) return directLink
            val resourceTitle = obj["resources"].arrOrNull?.firstOrNull().objOrNull
                ?.get("uiElement").objOrNull?.get("mainTitle").objOrNull?.str("title")
            if (resourceTitle != null) return resourceTitle
        }
        return null
    }

    private fun extractAwards(creatives: JsonArray?): Pair<List<String>, String?> {
        if (creatives == null) return emptyList<String>() to null
        val awards = LinkedHashSet<String>()
        var totalText: String? = null
        for (el in creatives) {
            val obj = el.objOrNull ?: continue
            if (obj.str("creativeType") != "songAward") continue
            if (totalText == null) {
                totalText = obj["uiElement"].objOrNull?.get("buttons").arrOrNull
                    ?.firstOrNull().objOrNull?.str("text")
            }
            obj["resources"].arrOrNull?.forEach { resEl ->
                val ui = resEl.objOrNull?.get("uiElement").objOrNull ?: return@forEach
                val main = ui["mainTitle"].objOrNull?.str("title")
                val sub = ui["subTitle"].objOrNull?.str("title")
                val combined = when {
                    !main.isNullOrBlank() && !sub.isNullOrBlank() && !main.contains(sub) -> "$main · $sub"
                    !main.isNullOrBlank() -> main
                    !sub.isNullOrBlank() -> sub
                    else -> null
                }
                if (combined != null) awards.add(combined)
            }
        }
        return awards.toList() to totalText
    }

    private fun parseMusicMemory(block: JsonObject?): SongMusicMemory? {
        val creatives = block?.get("creatives").arrOrNull ?: return null
        var firstDate = ""
        var season = ""
        var period = ""
        var playCount = 0
        var playCountText = ""

        for (cEl in creatives) {
            val resources = cEl.objOrNull?.get("resources").arrOrNull ?: continue
            for (rEl in resources) {
                val res = rEl.objOrNull ?: continue
                val ext = res["resourceExt"].objOrNull ?: continue
                ext["musicFirstListenDto"].objOrNull?.let { dto ->
                    firstDate = dto.str("date").orEmpty().ifBlank { firstDate }
                    season = dto.str("season").orEmpty().ifBlank { season }
                    period = dto.str("period").orEmpty().ifBlank { period }
                }
                ext["musicTotalPlayDto"].objOrNull?.let { dto ->
                    playCount = dto["playCount"]?.jsonPrimitive?.intOrNull ?: playCount
                    playCountText = dto.str("text").orEmpty().ifBlank { playCountText }
                }
            }
        }
        return SongMusicMemory(
            firstListenDate = firstDate,
            season = season,
            period = period,
            playCount = playCount,
            playCountText = playCountText
        )
    }

    private fun parseSimilarSongs(block: JsonObject?): List<SongWikiSimilarSong> {
        val creatives = block?.get("creatives").arrOrNull ?: return emptyList()
        val result = ArrayList<SongWikiSimilarSong>()
        val seenIds = HashSet<Long>()
        for (cEl in creatives) {
            val resources = cEl.objOrNull?.get("resources").arrOrNull ?: continue
            for (rEl in resources) {
                val res = rEl.objOrNull ?: continue
                if (res.str("resourceType") != "SONG") continue
                if (res["valid"]?.jsonPrimitive?.booleanOrNull == false) continue
                val songId = res["resourceId"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L } ?: continue
                if (!seenIds.add(songId)) continue
                val ui = res["uiElement"].objOrNull ?: continue
                val title = ui["mainTitle"].objOrNull?.str("title") ?: continue
                val artist = ui["subTitle"].objOrNull?.str("title")
                    ?: ui["subTitles"].arrOrNull?.mapNotNull { it.objOrNull?.str("title") }?.joinToString("/")
                    ?: ""
                val coverUrl = ui["images"].arrOrNull?.firstOrNull().objOrNull?.str("imageUrl")
                    ?.replace("http://", "https://")
                    ?: ui["image"].objOrNull?.str("imageUrl")?.replace("http://", "https://")
                result.add(SongWikiSimilarSong(songId = songId, title = title, artist = artist, coverUrl = coverUrl))
            }
        }
        return result
    }

    private fun parseRelatedPlaylists(block: JsonObject?): List<SongWikiRelatedPlaylist> {
        val creatives = block?.get("creatives").arrOrNull ?: return emptyList()
        val result = ArrayList<SongWikiRelatedPlaylist>()
        val seenIds = HashSet<Long>()
        for (cEl in creatives) {
            val resources = cEl.objOrNull?.get("resources").arrOrNull ?: continue
            for (rEl in resources) {
                val res = rEl.objOrNull ?: continue
                if (res.str("resourceType") != "PLAYLIST") continue
                val playlistId = res["resourceId"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L } ?: continue
                if (!seenIds.add(playlistId)) continue
                val ui = res["uiElement"].objOrNull ?: continue
                val name = ui["mainTitle"].objOrNull?.str("title") ?: continue
                val coverUrl = ui["images"].arrOrNull?.firstOrNull().objOrNull?.str("imageUrl")
                    ?.replace("http://", "https://")
                    ?: ui["image"].objOrNull?.str("imageUrl")?.replace("http://", "https://")
                val playCount = res["resourceExt"].objOrNull?.get("playCount")?.jsonPrimitive?.longOrNull ?: 0L
                result.add(
                    SongWikiRelatedPlaylist(
                        playlistId = playlistId,
                        name = name,
                        coverUrl = coverUrl,
                        playCount = playCount
                    )
                )
            }
        }
        return result
    }
}
