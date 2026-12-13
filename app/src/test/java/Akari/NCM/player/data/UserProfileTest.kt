package Akari.NCM.player.data

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.UserProfile
import Akari.NCM.player.core.UserProfileValidator
import Akari.NCM.player.core.VipTier
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UserProfileTest {

    private lateinit var context: Context
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("ncm_user_session", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        File(context.filesDir, UserSessionManager.GUEST_AVATAR_FILENAME).delete()
    }

    @After
    fun tearDown() {
        context.getSharedPreferences("ncm_user_session", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        File(context.filesDir, UserSessionManager.GUEST_AVATAR_FILENAME).delete()
    }

    // ==========================================
    // Nickname Regex Validation Tests
    // ==========================================

    @Test
    fun `valid nicknames with Chinese letters hyphen and underscore are accepted`() {
        val validCases = listOf(
            "AB",
            "雨音",
            "a_",
            "--",
            "__",
            "Akari_Chan",
            "Ame-Player",
            "雨音_Ame-Player",
            "a".repeat(24),
            "雨".repeat(24),
            "中A_b-C文dE_f-G"
        )
        for (nickname in validCases) {
            assertTrue("Expected valid nickname: $nickname", UserProfileValidator.isValidNickname(nickname))
            val result = UserProfileValidator.validateNickname(nickname)
            assertTrue("Expected validateNickname valid for: $nickname", result.isValid)
            assertNull("Expected no error message for: $nickname", result.errorMessage)
        }
    }

    @Test
    fun `invalid nicknames rejected for length and disallowed characters`() {
        val invalidCases = listOf(
            "",                 // empty
            "a",                // too short (1 char)
            "雨",               // too short (1 Han char)
            "_",                // too short (1 symbol)
            "a".repeat(25),     // too long (25 chars)
            "雨".repeat(25),    // too long (25 Han chars)
            "Ame User",         // contains space
            " Akari",           // leading space
            "Akari ",           // trailing space
            "Ame25",            // contains digits
            "用户123",           // contains digits
            "12345",            // only digits
            "Akari@NCM",        // contains @
            "Ame.Player",       // contains dot
            "雨音~",             // contains tilde
            "Ame!Player",       // contains exclamation mark
            "Akari😊",          // contains emoji
            "アイウ"             // Katakana (outside \u4E00-\u9FFF)
        )
        for (nickname in invalidCases) {
            assertFalse("Expected invalid nickname: '$nickname'", UserProfileValidator.isValidNickname(nickname))
            val result = UserProfileValidator.validateNickname(nickname)
            assertFalse("Expected validateNickname invalid for: '$nickname'", result.isValid)
            assertNotNull("Expected error message for: '$nickname'", result.errorMessage)
        }
    }

    @Test
    fun `normalizeGender clamps unknown values to secret`() {
        assertEquals(UserProfile.GENDER_SECRET, UserProfileValidator.normalizeGender(0))
        assertEquals(UserProfile.GENDER_MALE, UserProfileValidator.normalizeGender(1))
        assertEquals(UserProfile.GENDER_FEMALE, UserProfileValidator.normalizeGender(2))
        assertEquals(UserProfile.GENDER_SECRET, UserProfileValidator.normalizeGender(-1))
        assertEquals(UserProfile.GENDER_SECRET, UserProfileValidator.normalizeGender(3))
        assertEquals(UserProfile.GENDER_SECRET, UserProfileValidator.normalizeGender(99))
    }

    // ==========================================
    // UserProfile JSON Backward-Compatibility Tests
    // ==========================================

    @Test
    fun `legacy UserProfile JSON deserializes cleanly with default values for new fields`() {
        val legacyJson = """
            {
              "userId": 12345678,
              "nickname": "LegacyUser",
              "avatarUrl": "https://p1.music.126.net/avatar.jpg",
              "vipType": 11,
              "signature": "old bio",
              "isSvip": true,
              "redVipLevel": 6,
              "entitlementVersion": 3
            }
        """.trimIndent()

        val decoded = json.decodeFromString<UserProfile>(legacyJson)
        assertEquals(12345678L, decoded.userId)
        assertEquals("LegacyUser", decoded.nickname)
        assertEquals("https://p1.music.126.net/avatar.jpg", decoded.avatarUrl)
        assertEquals(11, decoded.vipType)
        assertEquals("old bio", decoded.signature)
        assertTrue(decoded.isSvip)
        assertEquals(VipTier.SVIP, decoded.vipTier)
        assertEquals(6, decoded.redVipLevel)

        // New fields fall back safely to defaults
        assertEquals(0, decoded.gender)
        assertEquals("保密", decoded.genderLabel)
        assertEquals(0L, decoded.birthday)
        assertEquals(0, decoded.province)
        assertEquals(0, decoded.city)
        assertEquals(0, decoded.level)
        assertEquals(0, decoded.listenSongs)
        assertEquals(0, decoded.follows)
        assertEquals(0, decoded.followeds)
        assertEquals(0, decoded.createDays)
        assertEquals("", decoded.backgroundUrl)
    }

    @Test
    fun `expanded UserProfile JSON round-trip preserves all fields`() {
        val original = UserProfile(
            userId = 987654L,
            nickname = "雨音_Ame",
            avatarUrl = "https://p2.music.126.net/new.jpg",
            vipType = 11,
            signature = "聆听雨声",
            isSvip = false,
            redVipLevel = 4,
            gender = UserProfile.GENDER_FEMALE,
            birthday = 946656000000L,
            province = 310000,
            city = 310100,
            level = 9,
            listenSongs = 4321,
            follows = 55,
            followeds = 128,
            createDays = 1024,
            backgroundUrl = "https://p2.music.126.net/bg.jpg"
        )

        val encoded = json.encodeToString(original)
        val decoded = json.decodeFromString<UserProfile>(encoded)
        assertEquals(original, decoded)
        assertEquals(VipTier.VIP, decoded.vipTier)
        assertEquals("女", decoded.genderLabel)
    }

    // ==========================================
    // Guest Profile Defaults & Persistence Tests
    // ==========================================

    @Test
    fun `guest profile provides expected defaults before any edits`() {
        val manager = UserSessionManager(context)
        val guest = manager.guestProfileState.value

        assertEquals(0L, guest.userId)
        assertEquals("Ame User", guest.nickname)
        assertEquals("还没登录网易云哦~ 昇天", guest.signature)
        assertEquals("", guest.avatarUrl)
        assertEquals(0, guest.gender)
        assertEquals(guest, manager.getActiveProfile())
    }

    @Test
    fun `guest profile edits persist across manager recreation and survive login logout`() {
        val manager1 = UserSessionManager(context)

        val updatedGuest = manager1.updateGuestProfile(
            nickname = "雨音_Ame-Test",
            signature = "自定义访客简介",
            gender = UserProfile.GENDER_MALE,
            avatarPath = "/custom/path/guest_avatar.jpg"
        )
        assertEquals("雨音_Ame-Test", updatedGuest.nickname)
        assertEquals("自定义访客简介", updatedGuest.signature)
        assertEquals(UserProfile.GENDER_MALE, updatedGuest.gender)
        assertEquals("/custom/path/guest_avatar.jpg", updatedGuest.avatarUrl)
        assertEquals(updatedGuest, manager1.guestProfileState.value)

        // Simulate logging in as a NetEase user
        manager1.saveCookie("MUSIC_U=test_token_12345")
        val cloudProfile = UserProfile(
            userId = 424242L,
            nickname = "云端用户",
            avatarUrl = "https://p1.music.126.net/cloud.jpg",
            signature = "云端简介",
            gender = UserProfile.GENDER_FEMALE,
            level = 8
        )
        manager1.saveUserProfile(cloudProfile)
        assertEquals(cloudProfile, manager1.getActiveProfile())

        // Logging out must clear cloud session while preserving guest profile intact
        manager1.clearSession()
        assertFalse(manager1.isLoggedIn())
        assertNull(manager1.userProfileState.value)
        assertEquals(updatedGuest, manager1.guestProfileState.value)
        assertEquals(updatedGuest, manager1.getActiveProfile())

        // Recreate UserSessionManager (simulating app restart)
        val manager2 = UserSessionManager(context)
        val restored = manager2.guestProfileState.value
        assertEquals("雨音_Ame-Test", restored.nickname)
        assertEquals("自定义访客简介", restored.signature)
        assertEquals(UserProfile.GENDER_MALE, restored.gender)
        assertEquals("/custom/path/guest_avatar.jpg", restored.avatarUrl)
    }

    @Test
    fun `guest avatar bytes save to filesDir and reset cleanly`() {
        val manager = UserSessionManager(context)
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())

        val savedPath = manager.saveGuestAvatarBytes(fakeJpeg)
        assertNotNull(savedPath)
        val avatarFile = File(savedPath!!)
        assertTrue(avatarFile.exists())
        assertEquals(UserSessionManager.GUEST_AVATAR_FILENAME, avatarFile.name)
        assertEquals(savedPath, manager.guestProfileState.value.avatarUrl)

        // Reset restores empty avatarUrl and deletes local file
        val afterReset = manager.resetGuestAvatar()
        assertEquals("", afterReset.avatarUrl)
        assertEquals("", manager.guestProfileState.value.avatarUrl)
        assertFalse(avatarFile.exists())
    }

    @Test
    fun `guest signature can be cleared to empty string and stays empty`() {
        val manager = UserSessionManager(context)
        manager.updateGuestProfile(signature = "")

        val reloaded = UserSessionManager(context)
        assertEquals("", reloaded.guestProfileState.value.signature)
    }

    // ==========================================
    // NcmApi Profile Detail & NOS Parsing Tests
    // ==========================================

    @Test
    fun `parseUserProfileFromResponses merges account and detail payloads accurately`() {
        val accountJson = Json.parseToJsonElement(
            """
            {
              "code": 200,
              "account": { "id": 777888, "userName": "fallback_name" },
              "profile": {
                "userId": 777888,
                "nickname": "OldNick",
                "avatarUrl": "https://p1.music.126.net/old.jpg",
                "vipType": 11
              }
            }
            """.trimIndent()
        ).jsonObject

        val detailJson = Json.parseToJsonElement(
            """
            {
              "code": 200,
              "level": 10,
              "listenSongs": 9876,
              "createDays": 1500,
              "profile": {
                "userId": 777888,
                "nickname": "新昵称_Ame",
                "avatarUrl": "https://p1.music.126.net/new.jpg",
                "backgroundUrl": "https://p1.music.126.net/bg.jpg",
                "vipType": 11,
                "signature": "音乐与雨",
                "gender": 2,
                "birthday": 946656000000,
                "province": 310000,
                "city": 310100,
                "follows": 36,
                "followeds": 512
              }
            }
            """.trimIndent()
        ).jsonObject

        val profile = NcmApi.parseUserProfileFromResponses(
            accountJson = accountJson,
            detailJson = detailJson,
            isSvip = true,
            redVipLevel = 7
        )

        assertNotNull(profile)
        profile!!
        assertEquals(777888L, profile.userId)
        assertEquals("新昵称_Ame", profile.nickname)
        assertEquals("https://p1.music.126.net/new.jpg", profile.avatarUrl)
        assertEquals("https://p1.music.126.net/bg.jpg", profile.backgroundUrl)
        assertEquals(11, profile.vipType)
        assertEquals("音乐与雨", profile.signature)
        assertEquals(UserProfile.GENDER_FEMALE, profile.gender)
        assertEquals(946656000000L, profile.birthday)
        assertEquals(310000, profile.province)
        assertEquals(310100, profile.city)
        assertEquals(10, profile.level)
        assertEquals(9876, profile.listenSongs)
        assertEquals(36, profile.follows)
        assertEquals(512, profile.followeds)
        assertEquals(1500, profile.createDays)
        assertTrue(profile.isSvip)
        assertEquals(7, profile.redVipLevel)
        assertEquals(VipTier.SVIP, profile.vipTier)
    }

    @Test
    fun `parseNosTokenAllocResponse parses valid token and rejects error codes`() {
        val okBody = """
            {
              "code": 200,
              "result": {
                "token": "UPLOAD_TOKEN_XYZ",
                "objectKey": "obj/abc/123.jpg",
                "docId": "109951168888888888"
              }
            }
        """.trimIndent()

        val parsed = NcmApi.parseNosTokenAllocResponse(okBody)
        assertNotNull(parsed)
        assertEquals("UPLOAD_TOKEN_XYZ", parsed!!.first)
        assertEquals("obj/abc/123.jpg", parsed.second)
        assertEquals("109951168888888888", parsed.third)

        assertNull(NcmApi.parseNosTokenAllocResponse("""{"code": 301, "message": "需要登录"}"""))
        assertNull(NcmApi.parseNosTokenAllocResponse("""{"code": 200, "result": {"token": ""}}"""))
    }

    @Test
    fun `extractApiErrorMessage prefers server message and maps common error codes`() {
        val withMsg = Json.parseToJsonElement("""{"code": 400, "message": "该昵称已被占用"}""").jsonObject
        assertEquals("该昵称已被占用", NcmApi.extractApiErrorMessage(withMsg, "默认错误"))

        val code301 = Json.parseToJsonElement("""{"code": 301}""").jsonObject
        assertTrue(NcmApi.extractApiErrorMessage(code301, "默认错误").contains("登录"))

        val code405 = Json.parseToJsonElement("""{"code": 405}""").jsonObject
        assertTrue(NcmApi.extractApiErrorMessage(code405, "默认错误").contains("频繁"))
    }
}
