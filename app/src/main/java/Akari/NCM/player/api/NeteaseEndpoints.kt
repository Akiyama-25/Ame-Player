package Akari.NCM.player.api

/**
 * NetEase Cloud Music official endpoints and host routing constants.
 */
internal object NeteaseEndpoints {
    const val HOST_DEFAULT = "https://music.163.com"
    const val HOST_SERVICE = "https://interface.music.163.com"

    // EAPI endpoints (actual URL paths start with /eapi, plain crypto paths start with /api)
    const val PATH_EAPI_CLOUDSEARCH = "/api/cloudsearch/pc"
    const val URL_EAPI_CLOUDSEARCH = "$HOST_SERVICE/eapi/cloudsearch/pc"

    const val PATH_EAPI_SONG_DETAIL = "/api/v3/song/detail"
    const val URL_EAPI_SONG_DETAIL = "$HOST_SERVICE/eapi/v3/song/detail"

    const val PATH_EAPI_SONG_MUSIC_DETAIL = "/api/song/music/detail/get"
    const val URL_EAPI_SONG_MUSIC_DETAIL = "$HOST_SERVICE/eapi/song/music/detail/get"

    const val PATH_EAPI_SONG_URL = "/api/song/enhance/player/url/v1"
    const val URL_EAPI_SONG_URL = "$HOST_SERVICE/eapi/song/enhance/player/url/v1"

    const val PATH_EAPI_SONG_LYRIC = "/api/song/lyric/v1"
    const val URL_EAPI_SONG_LYRIC = "$HOST_SERVICE/eapi/song/lyric/v1"

    const val PATH_EAPI_PLAYLIST_DETAIL = "/api/v6/playlist/detail"
    const val URL_EAPI_PLAYLIST_DETAIL = "$HOST_SERVICE/eapi/v6/playlist/detail"

    const val PATH_EAPI_USER_PLAYLIST = "/api/user/playlist"
    const val URL_EAPI_USER_PLAYLIST = "$HOST_SERVICE/eapi/user/playlist"

    const val PATH_EAPI_PLAYLIST_CREATE = "/api/playlist/create"
    const val URL_EAPI_PLAYLIST_CREATE = "$HOST_SERVICE/eapi/playlist/create"
    const val URL_WEAPI_PLAYLIST_CREATE = "$HOST_DEFAULT/weapi/playlist/create"

    const val URL_WEAPI_PLAYLIST_UPDATE_NAME = "$HOST_DEFAULT/weapi/playlist/update/name"
    const val URL_WEAPI_PLAYLIST_DESC_UPDATE = "$HOST_DEFAULT/weapi/playlist/desc/update"
    const val URL_WEAPI_PLAYLIST_TAGS_UPDATE = "$HOST_DEFAULT/weapi/playlist/tags/update"
    const val URL_WEAPI_PLAYLIST_COVER_UPDATE = "$HOST_DEFAULT/weapi/playlist/cover/update"

    const val PATH_EAPI_PLAYLIST_PRIVACY = "/api/playlist/update/privacy"
    const val URL_EAPI_PLAYLIST_PRIVACY = "$HOST_SERVICE/eapi/playlist/update/privacy"
    const val URL_WEAPI_PLAYLIST_PRIVACY = "$HOST_DEFAULT/weapi/playlist/update/privacy"

    const val PATH_EAPI_SONG_ORDER_UPDATE = "/api/song/order/update"
    const val URL_EAPI_SONG_ORDER_UPDATE = "$HOST_SERVICE/eapi/song/order/update"
    const val URL_WEAPI_SONG_ORDER_UPDATE = "$HOST_DEFAULT/weapi/song/order/update"

    const val PATH_EAPI_ALBUM_SUBLIST = "/api/album/sublist"
    const val URL_EAPI_ALBUM_SUBLIST = "$HOST_SERVICE/eapi/album/sublist"

    const val PATH_EAPI_USER_ACCOUNT = "/api/nuser/account/get"
    const val URL_EAPI_USER_ACCOUNT = "$HOST_SERVICE/eapi/nuser/account/get"

    const val PATH_EAPI_USER_DETAIL = "/api/v1/user/detail"
    const val URL_EAPI_USER_DETAIL = "$HOST_SERVICE/eapi/v1/user/detail"

    const val PATH_EAPI_VIP_INFO = "/api/music-vip-membership/client/vip/info"
    const val URL_EAPI_VIP_INFO = "$HOST_SERVICE/eapi/music-vip-membership/client/vip/info"

    const val PATH_EAPI_SONG_LIKE_GET = "/api/song/like/get"
    const val URL_EAPI_SONG_LIKE_GET = "$HOST_SERVICE/eapi/song/like/get"
    const val URL_WEAPI_SONG_LIKE_GET = "$HOST_DEFAULT/weapi/song/like/get"

    const val PATH_EAPI_HOMEPAGE_BLOCK = "/api/homepage/block/page"
    const val URL_EAPI_HOMEPAGE_BLOCK = "$HOST_SERVICE/eapi/homepage/block/page"

    const val PATH_EAPI_HOMEPAGE_DRAGON_BALL = "/api/homepage/dragon/ball/static"
    const val URL_EAPI_HOMEPAGE_DRAGON_BALL = "$HOST_SERVICE/eapi/homepage/dragon/ball/static"

    const val PATH_EAPI_RECOMMEND_SONGS = "/api/v3/discovery/recommend/songs"
    const val URL_EAPI_RECOMMEND_SONGS = "$HOST_SERVICE/eapi/v3/discovery/recommend/songs"

    // Infinite recommendation endpoints (Simi Song / Personal FM / Heartbeat Intelligence List)
    const val PATH_EAPI_SIMI_SONG = "/api/v1/discovery/simiSong"
    const val URL_EAPI_SIMI_SONG = "$HOST_SERVICE/eapi/v1/discovery/simiSong"
    const val URL_WEAPI_SIMI_SONG = "$HOST_DEFAULT/weapi/v1/discovery/simiSong"

    const val PATH_EAPI_PERSONAL_FM = "/api/v1/radio/get"
    const val URL_EAPI_PERSONAL_FM = "$HOST_SERVICE/eapi/v1/radio/get"
    const val URL_WEAPI_PERSONAL_FM = "$HOST_DEFAULT/weapi/v1/radio/get"

    const val PATH_EAPI_INTELLIGENCE_LIST = "/api/playmode/intelligence/list"
    const val URL_EAPI_INTELLIGENCE_LIST = "$HOST_SERVICE/eapi/playmode/intelligence/list"
    const val URL_WEAPI_INTELLIGENCE_LIST = "$HOST_DEFAULT/weapi/playmode/intelligence/list"

    // WEAPI endpoints
    const val URL_WEAPI_LOGIN_QR_KEY = "$HOST_DEFAULT/weapi/login/qrcode/unikey"
    const val URL_WEAPI_LOGIN_QR_CHECK = "$HOST_DEFAULT/weapi/login/qrcode/client/login"
    const val URL_WEAPI_SONG_LIKE = "$HOST_DEFAULT/weapi/radio/like"
    const val URL_WEAPI_PLAYLIST_MANIPULATE = "$HOST_DEFAULT/weapi/playlist/manipulate/tracks"
    const val PATH_EAPI_PLAYLIST_ORDER_UPDATE = "/api/playlist/order/update"
    const val URL_EAPI_PLAYLIST_ORDER_UPDATE = "$HOST_SERVICE/eapi/playlist/order/update"
    const val URL_WEAPI_PLAYLIST_ORDER_UPDATE = "$HOST_DEFAULT/weapi/playlist/order/update"
    const val URL_WEAPI_RECOMMEND_RESOURCE = "$HOST_DEFAULT/weapi/v1/discovery/recommend/resource"
    const val URL_WEAPI_TOP_PLAYLIST_HIGHQUALITY = "$HOST_DEFAULT/weapi/playlist/highquality/list"

    // User detail, profile update, and avatar upload endpoints
    const val URL_WEAPI_USER_DETAIL_PREFIX = "$HOST_DEFAULT/weapi/v1/user/detail/"
    const val URL_WEAPI_USER_PROFILE_UPDATE = "$HOST_DEFAULT/weapi/user/profile/update"
    const val PATH_EAPI_USER_PROFILE_UPDATE = "/api/user/profile/update"
    const val URL_EAPI_USER_PROFILE_UPDATE = "$HOST_SERVICE/eapi/user/profile/update"
    const val URL_WEAPI_NOS_TOKEN_ALLOC = "$HOST_DEFAULT/weapi/nos/token/alloc"
    const val URL_WEAPI_USER_AVATAR_UPLOAD = "$HOST_DEFAULT/weapi/user/avatar/upload/v1"
    const val HOST_NOS_UPLOAD = "https://nosup-hz1.127.net"
    const val NOS_AVATAR_BUCKET = "yyimgs"

    // Audio recognition (Shazam v2 audio fingerprint match)
    const val URL_AUDIO_MATCH = "$HOST_SERVICE/api/music/audio/match"

    // MV & Dynamic Cover endpoints
    const val PATH_EAPI_MV_DETAIL = "/api/v1/mv/detail"
    const val URL_EAPI_MV_DETAIL = "$HOST_SERVICE/eapi/v1/mv/detail"
    const val URL_WEAPI_MV_DETAIL = "$HOST_DEFAULT/weapi/v1/mv/detail"

    const val PATH_EAPI_MV_URL = "/api/song/enhance/play/mv/url"
    const val URL_EAPI_MV_URL = "$HOST_SERVICE/eapi/song/enhance/play/mv/url"
    const val URL_WEAPI_MV_URL = "$HOST_DEFAULT/weapi/song/enhance/play/mv/url"

    const val PATH_EAPI_SIMI_MV = "/api/discovery/simiMV"
    const val URL_EAPI_SIMI_MV = "$HOST_SERVICE/eapi/discovery/simiMV"
    const val URL_WEAPI_SIMI_MV = "$HOST_DEFAULT/weapi/discovery/simiMV"

    const val PATH_EAPI_SONG_DYNAMIC_COVER = "/api/song/dynamic/cover"
    const val URL_EAPI_SONG_DYNAMIC_COVER = "$HOST_SERVICE/eapi/song/dynamic/cover"
    const val URL_WEAPI_SONG_DYNAMIC_COVER = "$HOST_DEFAULT/weapi/song/dynamic/cover"

    const val QR_LOGIN_URL_PREFIX = "https://music.163.com/login?codekey="
}