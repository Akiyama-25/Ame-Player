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

    // Listen Together (Duo 1v1) endpoints
    const val URL_WEAPI_LT_STATUS = "$HOST_DEFAULT/weapi/listen/together/status/get"
    const val PATH_EAPI_LT_ROOM_CREATE = "/api/listen/together/room/create"
    const val URL_EAPI_LT_ROOM_CREATE = "$HOST_SERVICE/eapi/listen/together/room/create"
    const val PATH_EAPI_LT_ROOM_CHECK = "/api/listen/together/room/check"
    const val URL_EAPI_LT_ROOM_CHECK = "$HOST_SERVICE/eapi/listen/together/room/check"
    const val PATH_EAPI_LT_ACCEPT = "/api/listen/together/play/invitation/accept"
    const val URL_EAPI_LT_ACCEPT = "$HOST_SERVICE/eapi/listen/together/play/invitation/accept"
    const val PATH_EAPI_LT_END = "/api/listen/together/end/v2"
    const val URL_EAPI_LT_END = "$HOST_SERVICE/eapi/listen/together/end/v2"
    const val PATH_EAPI_LT_HEARTBEAT = "/api/listen/together/heartbeat"
    const val URL_EAPI_LT_HEARTBEAT = "$HOST_SERVICE/eapi/listen/together/heartbeat"
    const val PATH_EAPI_LT_PLAY_COMMAND = "/api/listen/together/play/command/report"
    const val URL_EAPI_LT_PLAY_COMMAND = "$HOST_SERVICE/eapi/listen/together/play/command/report"
    const val PATH_EAPI_LT_SYNC_PLAYLIST_GET = "/api/listen/together/sync/playlist/get"
    const val URL_EAPI_LT_SYNC_PLAYLIST_GET = "$HOST_SERVICE/eapi/listen/together/sync/playlist/get"
    const val PATH_EAPI_LT_SYNC_LIST_COMMAND = "/api/listen/together/sync/list/command/report"
    const val URL_EAPI_LT_SYNC_LIST_COMMAND = "$HOST_SERVICE/eapi/listen/together/sync/list/command/report"

    // Listen Together (Multi / Music Party) endpoints
    const val PATH_EAPI_LT_MULTI_LANDING = "/api/listen/together/multi/landing/info/get"
    const val URL_EAPI_LT_MULTI_LANDING = "$HOST_SERVICE/eapi/listen/together/multi/landing/info/get"
    const val PATH_EAPI_LT_MULTI_ROOM_CREATE = "/api/listen/together/multi/room/create"
    const val URL_EAPI_LT_MULTI_ROOM_CREATE = "$HOST_SERVICE/eapi/listen/together/multi/room/create"
    const val PATH_EAPI_LT_MULTI_INVITE = "/api/listen/together/multi/invite"
    const val URL_EAPI_LT_MULTI_INVITE = "$HOST_SERVICE/eapi/listen/together/multi/invite"
    const val PATH_EAPI_LT_MULTI_MATCH = "/api/listen/together/multi/match"
    const val URL_EAPI_LT_MULTI_MATCH = "$HOST_SERVICE/eapi/listen/together/multi/match"
    const val PATH_EAPI_LT_MULTI_MATCH_CANCEL = "/api/listen/together/multi/match/cancel"
    const val URL_EAPI_LT_MULTI_MATCH_CANCEL = "$HOST_SERVICE/eapi/listen/together/multi/match/cancel"
    const val PATH_EAPI_LT_MULTI_MATCH_ACK = "/api/listen/together/multi/match/ack"
    const val URL_EAPI_LT_MULTI_MATCH_ACK = "$HOST_SERVICE/eapi/listen/together/multi/match/ack"
    const val PATH_EAPI_LT_MULTI_STATUS_GET = "/api/listen/together/multi/match/status/get"
    const val URL_EAPI_LT_MULTI_STATUS_GET = "$HOST_SERVICE/eapi/listen/together/multi/match/status/get"
    const val PATH_EAPI_LT_MULTI_HEARTBEAT = "/api/listen/together/multi/match/heartbeat"
    const val URL_EAPI_LT_MULTI_HEARTBEAT = "$HOST_SERVICE/eapi/listen/together/multi/match/heartbeat"
    const val PATH_EAPI_LT_MULTI_EXIT = "/api/listen/together/multi/match/exit"
    const val URL_EAPI_LT_MULTI_EXIT = "$HOST_SERVICE/eapi/listen/together/multi/match/exit"
    const val PATH_EAPI_LT_MULTI_WAIT_LIST = "/api/listen/together/multi/match/wait/song/list"
    const val URL_EAPI_LT_MULTI_WAIT_LIST = "$HOST_SERVICE/eapi/listen/together/multi/match/wait/song/list"
    const val PATH_EAPI_LT_MULTI_USER_LIST = "/api/listen/together/multi/match/room/user/list"
    const val URL_EAPI_LT_MULTI_USER_LIST = "$HOST_SERVICE/eapi/listen/together/multi/match/room/user/list"
    const val PATH_EAPI_LT_MULTI_SONG_OPERATE = "/api/listen/together/multi/match/song/operate"
    const val URL_EAPI_LT_MULTI_SONG_OPERATE = "$HOST_SERVICE/eapi/listen/together/multi/match/song/operate"

    // Private inbox endpoints for Listen Together invite card discovery
    const val PATH_EAPI_MSG_PRIVATE_USERS = "/api/msg/private/users"
    const val URL_EAPI_MSG_PRIVATE_USERS = "$HOST_SERVICE/eapi/msg/private/users"
    const val PATH_EAPI_MSG_PRIVATE_HISTORY = "/api/msg/private/history"
    const val URL_EAPI_MSG_PRIVATE_HISTORY = "$HOST_SERVICE/eapi/msg/private/history"

    // Anti-cheat Dun v3 checkToken endpoint
    const val URL_DUN_CHECK_TOKEN_V3 = "https://ac.dun.163yun.com/v3/b?pn=YD00000558929251"

    // XEAPI host & anti-crawler device security key registration
    const val HOST_XEAPI = "https://interface3.music.163.com"
    const val URL_XEAPI_SECURITY_KEY_GET = "$HOST_SERVICE/api/gorilla/anti/crawler/security/key/get"

    // Song Wiki (Encyclopedia), Creators & Chorus endpoints
    const val URL_WEAPI_SONG_WIKI_SUMMARY = "$HOST_DEFAULT/weapi/song/play/about/block/page"
    const val URL_WEAPI_SONG_CREATORS = "$HOST_DEFAULT/weapi/song/creators"
    const val URL_WEAPI_ARTIST_DETAIL_PREFIX = "$HOST_DEFAULT/weapi/v1/artist/"
    const val PATH_EAPI_SONG_CHORUS = "/api/song/chorus"
    const val URL_EAPI_SONG_CHORUS = "$HOST_SERVICE/eapi/song/chorus"

    // Comments (read v2, floor replies, v1 fallback, like/unlike, XEAPI add/reply/delete)
    const val URL_WEAPI_COMMENTS_V2 = "$HOST_DEFAULT/weapi/v2/resource/comments"
    const val URL_WEAPI_COMMENT_FLOOR = "$HOST_DEFAULT/weapi/resource/comment/floor/get"
    const val PATH_EAPI_COMMENTS_V1_PREFIX = "/api/v1/resource/comments/"
    const val URL_EAPI_COMMENTS_V1_PREFIX = "$HOST_SERVICE/eapi/v1/resource/comments/"
    const val URL_WEAPI_COMMENT_LIKE = "$HOST_DEFAULT/weapi/v1/comment/like"
    const val URL_WEAPI_COMMENT_UNLIKE = "$HOST_DEFAULT/weapi/v1/comment/unlike"
    const val PATH_XEAPI_COMMENT_LIKE = "/api/v1/comment/like"
    const val URL_XEAPI_COMMENT_LIKE = "$HOST_XEAPI/xeapi/v1/comment/like"
    const val PATH_XEAPI_COMMENT_UNLIKE = "/api/v1/comment/unlike"
    const val URL_XEAPI_COMMENT_UNLIKE = "$HOST_XEAPI/xeapi/v1/comment/unlike"
    const val PATH_XEAPI_COMMENT_ADD = "/api/resource/comments/add"
    const val URL_XEAPI_COMMENT_ADD = "$HOST_XEAPI/xeapi/resource/comments/add"
    const val PATH_XEAPI_COMMENT_REPLY = "/api/v1/resource/comments/reply"
    const val URL_XEAPI_COMMENT_REPLY = "$HOST_XEAPI/xeapi/v1/resource/comments/reply"
    const val PATH_XEAPI_COMMENT_DELETE = "/api/resource/comments/delete"
    const val URL_XEAPI_COMMENT_DELETE = "$HOST_XEAPI/xeapi/resource/comments/delete"

    // NetEase Cloud Drive (Private Cloud) endpoints
    const val URL_WEAPI_CLOUD_GET = "$HOST_DEFAULT/weapi/v1/cloud/get"
    const val URL_WEAPI_CLOUD_BY_IDS = "$HOST_DEFAULT/weapi/v1/cloud/get/byids"
    const val URL_WEAPI_CLOUD_DEL = "$HOST_DEFAULT/weapi/cloud/del"
    const val URL_WEAPI_CLOUD_MATCH = "$HOST_DEFAULT/weapi/cloud/user/song/match"
    // Note: server path spelling is intentionally "dowonload"
    const val PATH_EAPI_CLOUD_DOWNLOAD = "/api/cloud/dowonload"
    const val URL_EAPI_CLOUD_DOWNLOAD = "$HOST_SERVICE/eapi/cloud/dowonload"
    const val URL_WEAPI_CLOUD_UPLOAD_CHECK = "$HOST_DEFAULT/weapi/cloud/upload/check"
    const val URL_WEAPI_CLOUD_INFO_V2 = "$HOST_DEFAULT/weapi/upload/cloud/info/v2"
    const val URL_WEAPI_CLOUD_PUB_V2 = "$HOST_DEFAULT/weapi/cloud/pub/v2"
    const val URL_NOS_LBS = "https://wanproxy.127.net/lbs"
    const val NOS_CLOUD_AUDIO_BUCKET = "jd-musicrep-privatecloud-audio-public"

    const val QR_LOGIN_URL_PREFIX = "https://music.163.com/login?codekey="
}