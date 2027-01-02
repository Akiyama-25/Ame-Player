package Akari.NCM.player.core.comment

enum class CommentSortType(val wireValue: Int, val label: String) {
    RECOMMEND(99, "推荐"),
    HOT(2, "最热"),
    LATEST(3, "最新");

    fun cursorFor(pageNo: Int, pageSize: Int, previousCursor: String?): String {
        val safePage = pageNo.coerceAtLeast(1)
        val offset = (safePage - 1) * pageSize
        return when (this) {
            RECOMMEND -> offset.toString()
            HOT -> "normalHot#$offset"
            LATEST -> if (safePage <= 1) "0" else previousCursor.orEmpty().ifBlank { "0" }
        }
    }
}

data class CommentUser(
    val userId: Long = 0L,
    val nickname: String = "",
    val avatarUrl: String? = null,
    val vipType: Int = 0
)

data class CommentRepliedRef(
    val commentId: Long = 0L,
    val nickname: String = "",
    val content: String = "",
    val isDeleted: Boolean = false
)

data class SongCommentItem(
    val commentId: Long,
    val content: String,
    val timeMs: Long = 0L,
    val timeStr: String = "",
    val likedCount: Int = 0,
    val liked: Boolean = false,
    val user: CommentUser = CommentUser(),
    val ipLocation: String? = null,
    val replyCount: Int = 0,
    val beReplied: List<CommentRepliedRef> = emptyList(),
    val imageUrls: List<String> = emptyList(),
    val isOwner: Boolean = false
)

data class CommentPageResult(
    val comments: List<SongCommentItem> = emptyList(),
    val totalCount: Int = 0,
    val hasMore: Boolean = false,
    val nextCursor: String? = null,
    val sortType: CommentSortType = CommentSortType.RECOMMEND
)

data class FloorCommentPageResult(
    val ownerComment: SongCommentItem? = null,
    val comments: List<SongCommentItem> = emptyList(),
    val totalCount: Int = 0,
    val hasMore: Boolean = false,
    val nextTime: Long = -1L
)

data class CommentTimestampMatch(
    val startIndex: Int,
    val endIndex: Int,
    val label: String,
    val positionMs: Long
)

object CommentHelpers {
    const val SONG_THREAD_PREFIX = "R_SO_4_"
    const val MAX_COMMENT_LENGTH = 140

    fun songThreadId(songId: Long): String = "$SONG_THREAD_PREFIX$songId"

    private val TIMESTAMP_REGEX = Regex("""(?<!\d)(\d{1,2}):([0-5]\d)(?!\d)""")

    /**
     * Extracts clickable mm:ss timestamps embedded in NetEase song comments so users can seek directly.
     */
    fun extractTimestamps(content: String): List<CommentTimestampMatch> {
        if (content.isBlank()) return emptyList()
        return TIMESTAMP_REGEX.findAll(content).mapNotNull { match ->
            val minutes = match.groupValues[1].toLongOrNull() ?: return@mapNotNull null
            val seconds = match.groupValues[2].toLongOrNull() ?: return@mapNotNull null
            val positionMs = (minutes * 60L + seconds) * 1000L
            CommentTimestampMatch(
                startIndex = match.range.first,
                endIndex = match.range.last + 1,
                label = match.value,
                positionMs = positionMs
            )
        }.toList()
    }

    fun formatCompactCount(count: Int): String = when {
        count <= 0 -> ""
        count >= 100_000 -> "${count / 10_000}w+"
        count >= 10_000 -> String.format("%.1fw", count / 10_000f).removeSuffix(".0w") + if (count % 10_000 == 0) "w" else ""
        count >= 1_000 -> "999+"
        else -> count.toString()
    }
}
