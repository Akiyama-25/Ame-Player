package Akari.NCM.player.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeteaseEndpointsTest {
    @Test
    fun endpointsHaveCorrectHosts() {
        assertTrue(NeteaseEndpoints.URL_EAPI_CLOUDSEARCH.startsWith(NeteaseEndpoints.HOST_SERVICE))
        assertTrue(NeteaseEndpoints.URL_EAPI_SONG_DETAIL.startsWith(NeteaseEndpoints.HOST_SERVICE))
        assertTrue(NeteaseEndpoints.URL_EAPI_SONG_URL.startsWith(NeteaseEndpoints.HOST_SERVICE))
        assertTrue(NeteaseEndpoints.URL_EAPI_SONG_LYRIC.startsWith(NeteaseEndpoints.HOST_SERVICE))
        assertTrue(NeteaseEndpoints.URL_WEAPI_LOGIN_QR_KEY.startsWith(NeteaseEndpoints.HOST_DEFAULT))
        assertTrue(NeteaseEndpoints.URL_WEAPI_LOGIN_QR_CHECK.startsWith(NeteaseEndpoints.HOST_DEFAULT))
    }

    @Test
    fun qrLoginUrlPrefixIsValid() {
        assertEquals("https://music.163.com/login?codekey=", NeteaseEndpoints.QR_LOGIN_URL_PREFIX)
    }

    @Test
    fun profileAndAvatarEndpointsAreValid() {
        assertTrue(NeteaseEndpoints.URL_WEAPI_USER_DETAIL_PREFIX.startsWith(NeteaseEndpoints.HOST_DEFAULT))
        assertTrue(NeteaseEndpoints.URL_WEAPI_USER_DETAIL_PREFIX.endsWith("/weapi/v1/user/detail/"))
        assertEquals(
            "${NeteaseEndpoints.HOST_DEFAULT}/weapi/user/profile/update",
            NeteaseEndpoints.URL_WEAPI_USER_PROFILE_UPDATE
        )
        assertEquals("/api/user/profile/update", NeteaseEndpoints.PATH_EAPI_USER_PROFILE_UPDATE)
        assertTrue(NeteaseEndpoints.URL_EAPI_USER_PROFILE_UPDATE.startsWith(NeteaseEndpoints.HOST_SERVICE))
        assertEquals(
            "${NeteaseEndpoints.HOST_DEFAULT}/weapi/nos/token/alloc",
            NeteaseEndpoints.URL_WEAPI_NOS_TOKEN_ALLOC
        )
        assertEquals(
            "${NeteaseEndpoints.HOST_DEFAULT}/weapi/user/avatar/upload/v1",
            NeteaseEndpoints.URL_WEAPI_USER_AVATAR_UPLOAD
        )
        assertEquals("https://nosup-hz1.127.net", NeteaseEndpoints.HOST_NOS_UPLOAD)
        assertEquals("yyimgs", NeteaseEndpoints.NOS_AVATAR_BUCKET)
    }
}