package Akari.NCM.player.core.wiki

import Akari.NCM.player.core.PlayableMedia

data class SongWikiCreatorRole(
    val roleName: String,
    val names: List<String>
)

data class SongMusicMemory(
    val firstListenDate: String = "",
    val season: String = "",
    val period: String = "",
    val playCount: Int = 0,
    val playCountText: String = ""
) {
    val hasContent: Boolean
        get() = firstListenDate.isNotBlank() || playCount > 0 || playCountText.isNotBlank()
}

data class SongWikiSimilarSong(
    val songId: Long,
    val title: String,
    val artist: String,
    val coverUrl: String? = null
) {
    fun toPlayableMedia(): PlayableMedia.Online = PlayableMedia.Online(
        id = songId.toString(),
        title = title,
        artist = artist,
        album = "",
        coverUrl = coverUrl
    )
}

data class SongWikiRelatedPlaylist(
    val playlistId: Long,
    val name: String,
    val coverUrl: String? = null,
    val playCount: Long = 0L
)

data class SongWikiData(
    val songId: Long,
    val title: String,
    val artist: String,
    val album: String = "",
    val coverUrl: String? = null,
    val genres: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val language: String? = null,
    val bpm: Int? = null,
    val publishTimeMs: Long? = null,
    val albumCompany: String? = null,
    val awards: List<String> = emptyList(),
    val awardTotalText: String? = null,
    val appearances: List<String> = emptyList(),
    val musicMemory: SongMusicMemory? = null,
    val creatorRoles: List<SongWikiCreatorRole> = emptyList(),
    val similarSongs: List<SongWikiSimilarSong> = emptyList(),
    val relatedPlaylists: List<SongWikiRelatedPlaylist> = emptyList(),
    val chorusStartMs: Long? = null,
    val chorusEndMs: Long? = null
)

sealed class SongWikiResult {
    data class Success(val data: SongWikiData) : SongWikiResult()
    data object NotAvailable : SongWikiResult()
    data class Failed(val message: String) : SongWikiResult()
}

/**
 * Resolves a valid official NetEase song ID eligible for Wiki and Comments queries.
 * Returns null for unmatched private cloud tracks or local files without an official numeric ID.
 */
fun resolveNeteaseSongIdForWikiOrComments(media: PlayableMedia?): Long? {
    return when (media) {
        is PlayableMedia.Online -> {
            if (media.isCloudUnmatched) return null
            media.id.toLongOrNull()?.takeIf { it > 0L }
        }
        is PlayableMedia.LocalNcm -> {
            media.id.toLongOrNull()?.takeIf { it > 0L }
        }
        null -> null
    }
}
