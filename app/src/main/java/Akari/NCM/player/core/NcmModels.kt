package Akari.NCM.player.core

import kotlinx.serialization.Serializable

@Serializable
data class QrKeyResponse(
    val code: Int = 0,
    val data: QrKeyData? = null
) {
    @Serializable
    data class QrKeyData(val unikey: String = "")
}

@Serializable
data class QrCreateResponse(
    val code: Int = 0,
    val data: QrCreateData? = null
) {
    @Serializable
    data class QrCreateData(
        val qrurl: String = "",
        val qrimg: String = ""
    )
}

@Serializable
data class QrCheckResponse(
    val code: Int = 0,
    val message: String = "",
    val cookie: String = ""
)

@Serializable
data class UserProfile(
    val userId: Long = 0L,
    val nickname: String = "",
    val avatarUrl: String = "",
    val vipType: Int = 0,
    val signature: String = "",
    val isSvip: Boolean = false,
    val redVipLevel: Int = 0,
    val entitlementVersion: Int = CURRENT_ENTITLEMENT_VERSION,
    val gender: Int = GENDER_SECRET,
    val birthday: Long = 0L,
    val province: Int = 0,
    val city: Int = 0,
    val level: Int = 0,
    val listenSongs: Int = 0,
    val follows: Int = 0,
    val followeds: Int = 0,
    val createDays: Int = 0,
    val backgroundUrl: String = ""
) {
    val vipTier: VipTier
        get() = if (isSvip) VipTier.SVIP else if (vipType > 0) VipTier.VIP else VipTier.NONE

    val genderLabel: String
        get() = when (gender) {
            GENDER_MALE -> "男"
            GENDER_FEMALE -> "女"
            else -> "保密"
        }

    companion object {
        const val CURRENT_ENTITLEMENT_VERSION = 3
        const val GENDER_SECRET = 0
        const val GENDER_MALE = 1
        const val GENDER_FEMALE = 2
    }
}

data class NicknameValidationResult(
    val isValid: Boolean,
    val errorMessage: String? = null
)

object UserProfileValidator {
    const val MIN_NICKNAME_LENGTH = 2
    const val MAX_NICKNAME_LENGTH = 24
    const val MAX_SIGNATURE_LENGTH = 300
    val NICKNAME_REGEX = Regex("^[\\u4E00-\\u9FFFa-zA-Z0-9_-]{2,24}$")
    private val ALLOWED_CHARS_REGEX = Regex("^[\\u4E00-\\u9FFFa-zA-Z0-9_-]+$")

    fun isValidNickname(nickname: String): Boolean = NICKNAME_REGEX.matches(nickname)

    fun validateNickname(nickname: String): NicknameValidationResult {
        if (nickname.isEmpty()) {
            return NicknameValidationResult(false, "昵称不能为空")
        }
        if (nickname.length < MIN_NICKNAME_LENGTH) {
            return NicknameValidationResult(false, "昵称至少需要 $MIN_NICKNAME_LENGTH 个字符")
        }
        if (nickname.length > MAX_NICKNAME_LENGTH) {
            return NicknameValidationResult(false, "昵称不能超过 $MAX_NICKNAME_LENGTH 个字符")
        }
        if (!ALLOWED_CHARS_REGEX.matches(nickname)) {
            return NicknameValidationResult(false, "昵称仅支持中文、英文字母、数字、\"-\" 和 \"_\"")
        }
        return NicknameValidationResult(true, null)
    }

    fun normalizeGender(gender: Int): Int = when (gender) {
        UserProfile.GENDER_MALE, UserProfile.GENDER_FEMALE -> gender
        else -> UserProfile.GENDER_SECRET
    }
}

@Serializable
data class NcmUserPlaylist(
    val id: Long = 0L,
    val name: String = "",
    val coverImgUrl: String = "",
    val trackCount: Int = 0,
    val playCount: Long = 0L,
    val creatorName: String = "",
    val description: String = "",
    val creatorUserId: Long = 0L,
    val subscribed: Boolean = false,
    val tags: List<String> = emptyList(),
    val privacy: Int = 0
)

data class UserCloudLibrary(
    val createdPlaylists: List<NcmUserPlaylist> = emptyList(),
    val subscribedPlaylists: List<NcmUserPlaylist> = emptyList(),
    val subscribedAlbums: List<NcmAlbum> = emptyList()
)

@Serializable
data class OnlinePlaylistTarget(
    val id: Long,
    val title: String = "",
    val coverImgUrl: String = "",
    val trackCount: Int = 0,
    val playCount: Long = 0L,
    val creatorName: String = "",
    val description: String = "",
    val isDailyRecommend: Boolean = false,
    val isAlbum: Boolean = false,
    val isArtist: Boolean = false
)

@Serializable
data class NcmAlbum(
    val id: Long,
    val name: String,
    val artistName: String,
    val picUrl: String? = null,
    val songCount: Int = 0,
    val publishTimeMs: Long = 0L,
    val transNames: List<String> = emptyList(),
    val alias: List<String> = emptyList()
)

@Serializable
data class NcmArtist(
    val id: Long,
    val name: String,
    val picUrl: String? = null,
    val albumCount: Int = 0,
    val songCount: Int = 0,
    val alias: List<String> = emptyList(),
    val trans: String? = null
)

data class NcmMixedSearchResult(
    val songs: List<PlayableMedia.Online> = emptyList(),
    val albums: List<NcmAlbum> = emptyList(),
    val artists: List<NcmArtist> = emptyList()
)

@Serializable
data class QrCheckResult(
    val status: QrStatus,
    val message: String = "",
    val cookie: String = ""
)

enum class QrStatus {
    EXPIRED,      // 800
    WAITING,      // 801
    SCANNING,     // 802
    SUCCESS,      // 803
    UNKNOWN
}
