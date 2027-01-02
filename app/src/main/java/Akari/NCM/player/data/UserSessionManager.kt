package Akari.NCM.player.data

import Akari.NCM.player.core.HomepageMode
import Akari.NCM.player.core.MvResolution
import Akari.NCM.player.core.QualityLevel
import Akari.NCM.player.core.UserProfile
import Akari.NCM.player.core.UserProfileValidator
import Akari.NCM.player.core.VipTier
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UserSessionManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    internal val appContext: Context get() = context
    private val prefs: SharedPreferences = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    internal var isWifiConnectedProvider: (() -> Boolean)? = null

    private val _cookieState = MutableStateFlow(getCookie())
    val cookieState: StateFlow<String> = _cookieState.asStateFlow()

    private val _qualityState = MutableStateFlow(getQualityLevel())
    val qualityState: StateFlow<QualityLevel> = _qualityState.asStateFlow()

    private val _networkQualityIsolationState = MutableStateFlow(isNetworkQualityIsolationEnabled())
    val networkQualityIsolationState: StateFlow<Boolean> = _networkQualityIsolationState.asStateFlow()

    private val _wifiQualityState = MutableStateFlow(getWifiQualityLevel())
    val wifiQualityState: StateFlow<QualityLevel> = _wifiQualityState.asStateFlow()

    private val _cellularQualityState = MutableStateFlow(getCellularQualityLevel())
    val cellularQualityState: StateFlow<QualityLevel> = _cellularQualityState.asStateFlow()

    private val _specialQualityFallbackState = MutableStateFlow(getSpecialQualityFallbackTarget())
    val specialQualityFallbackState: StateFlow<QualityLevel> = _specialQualityFallbackState.asStateFlow()

    private val _downloadQualityState = MutableStateFlow(getDownloadQualityLevel())
    val downloadQualityState: StateFlow<QualityLevel> = _downloadQualityState.asStateFlow()

    private val _autoDownloadOnFavoriteState = MutableStateFlow(isAutoDownloadOnFavoriteEnabled())
    val autoDownloadOnFavoriteState: StateFlow<Boolean> = _autoDownloadOnFavoriteState.asStateFlow()

    private val _autoDownloadWifiOnlyState = MutableStateFlow(isAutoDownloadWifiOnlyEnabled())
    val autoDownloadWifiOnlyState: StateFlow<Boolean> = _autoDownloadWifiOnlyState.asStateFlow()

    private val _downloadPathState = MutableStateFlow(getDownloadPath())
    val downloadPathState: StateFlow<String> = _downloadPathState.asStateFlow()

    private val _userProfileState = MutableStateFlow(getUserProfile())
    val userProfileState: StateFlow<UserProfile?> = _userProfileState.asStateFlow()

    private val _guestProfileState = MutableStateFlow(getGuestProfile())
    val guestProfileState: StateFlow<UserProfile> = _guestProfileState.asStateFlow()

    private val _apiBaseUrlState = MutableStateFlow(getApiBaseUrl())
    val apiBaseUrlState: StateFlow<String> = _apiBaseUrlState.asStateFlow()

    private val _homepageModeState = MutableStateFlow(getHomepageMode())
    val homepageModeState: StateFlow<HomepageMode> = _homepageModeState.asStateFlow()

    private val _mvNetworkResolutionIsolationState = MutableStateFlow(isMvNetworkResolutionIsolationEnabled())
    val mvNetworkResolutionIsolationState: StateFlow<Boolean> = _mvNetworkResolutionIsolationState.asStateFlow()

    private val _mvResolutionState = MutableStateFlow(getMvResolution())
    val mvResolutionState: StateFlow<MvResolution> = _mvResolutionState.asStateFlow()

    private val _mvWifiResolutionState = MutableStateFlow(getMvWifiResolution())
    val mvWifiResolutionState: StateFlow<MvResolution> = _mvWifiResolutionState.asStateFlow()

    private val _mvCellularResolutionState = MutableStateFlow(getMvCellularResolution())
    val mvCellularResolutionState: StateFlow<MvResolution> = _mvCellularResolutionState.asStateFlow()

    private val _bgVideoResolutionSeparatedState = MutableStateFlow(isBgVideoResolutionSeparated())
    val bgVideoResolutionSeparatedState: StateFlow<Boolean> = _bgVideoResolutionSeparatedState.asStateFlow()

    private val _bgVideoResolutionState = MutableStateFlow(getBgVideoResolution())
    val bgVideoResolutionState: StateFlow<MvResolution> = _bgVideoResolutionState.asStateFlow()

    private val _bgVideoWifiResolutionState = MutableStateFlow(getBgVideoWifiResolution())
    val bgVideoWifiResolutionState: StateFlow<MvResolution> = _bgVideoWifiResolutionState.asStateFlow()

    private val _bgVideoCellularResolutionState = MutableStateFlow(getBgVideoCellularResolution())
    val bgVideoCellularResolutionState: StateFlow<MvResolution> = _bgVideoCellularResolutionState.asStateFlow()

    private val _videoCacheMaxMbState = MutableStateFlow(getVideoCacheMaxMb())
    val videoCacheMaxMbState: StateFlow<Int> = _videoCacheMaxMbState.asStateFlow()

    private val _mvAutoResumeMusicOnExitState = MutableStateFlow(isMvAutoResumeMusicOnExitEnabled())
    val mvAutoResumeMusicOnExitState: StateFlow<Boolean> = _mvAutoResumeMusicOnExitState.asStateFlow()

    init {
        // 自动净化历史残留的脏 Cookie（移除 Path, Expires, Max-Age 等服务端指示）
        val raw = prefs.getString(KEY_COOKIE, "") ?: ""
        if (raw.isNotBlank()) {
            val cleaned = cleanCookieString(raw)
            if (cleaned != raw) {
                saveCookie(cleaned)
            }
        }
    }

    fun getCookie(): String {
        val raw = prefs.getString(KEY_COOKIE, "") ?: ""
        return cleanCookieString(raw)
    }

    fun saveCookie(cookie: String) {
        val cleaned = cleanCookieString(cookie)
        prefs.edit().putString(KEY_COOKIE, cleaned).apply()
        _cookieState.value = cleaned
    }

    fun clearSession() {
        prefs.edit()
            .remove(KEY_COOKIE)
            .remove(KEY_USER_PROFILE)
            .apply()
        _cookieState.value = ""
        _userProfileState.value = null
    }

    fun isLoggedIn(): Boolean {
        val cookie = getCookie()
        return cookie.contains("MUSIC_U") || cookie.isNotBlank()
    }

    fun isWifiConnected(): Boolean {
        isWifiConnectedProvider?.let { return it.invoke() }
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val activeNetwork = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        }.getOrDefault(true)
    }

    fun getQualityLevel(): QualityLevel {
        val value = prefs.getString(KEY_QUALITY, QualityLevel.EXHIGH.value) ?: QualityLevel.EXHIGH.value
        return QualityLevel.fromValue(value)
    }

    fun isNetworkQualityIsolationEnabled(): Boolean {
        return prefs.getBoolean(KEY_NETWORK_QUALITY_ISOLATION, false)
    }

    fun setNetworkQualityIsolationEnabled(enabled: Boolean) {
        val editor = prefs.edit().putBoolean(KEY_NETWORK_QUALITY_ISOLATION, enabled)
        if (enabled && !prefs.contains(KEY_WIFI_QUALITY)) {
            val currentUnified = getQualityLevel()
            editor.putString(KEY_WIFI_QUALITY, currentUnified.value)
            _wifiQualityState.value = currentUnified
        }
        editor.apply()
        _networkQualityIsolationState.value = enabled
    }

    fun getWifiQualityLevel(): QualityLevel {
        val raw = prefs.getString(KEY_WIFI_QUALITY, null)
        return if (raw != null) QualityLevel.fromValue(raw) else getQualityLevel()
    }

    fun getEffectiveWifiQualityLevel(): QualityLevel {
        return clampQualityByVipTier(getWifiQualityLevel())
    }

    fun saveWifiQualityLevel(level: QualityLevel) {
        prefs.edit().putString(KEY_WIFI_QUALITY, level.value).apply()
        _wifiQualityState.value = level
    }

    fun getCellularQualityLevel(): QualityLevel {
        val raw = prefs.getString(KEY_CELLULAR_QUALITY, null)
        return if (raw != null) QualityLevel.fromValue(raw) else QualityLevel.EXHIGH
    }

    fun getEffectiveCellularQualityLevel(): QualityLevel {
        return clampQualityByVipTier(getCellularQualityLevel())
    }

    fun saveCellularQualityLevel(level: QualityLevel) {
        prefs.edit().putString(KEY_CELLULAR_QUALITY, level.value).apply()
        _cellularQualityState.value = level
    }

    fun getActivePlaybackQualityLevel(isWifi: Boolean = isWifiConnected()): QualityLevel {
        return if (isNetworkQualityIsolationEnabled()) {
            if (isWifi) getWifiQualityLevel() else getCellularQualityLevel()
        } else {
            getQualityLevel()
        }
    }

    fun getEffectiveQualityLevel(isWifi: Boolean = isWifiConnected()): QualityLevel {
        return clampQualityByVipTier(getActivePlaybackQualityLevel(isWifi))
    }

    fun saveQualityLevel(level: QualityLevel) {
        prefs.edit().putString(KEY_QUALITY, level.value).apply()
        _qualityState.value = level
    }

    /**
     * 更新当前网络环境对应的默认播放音质（启用 Wi-Fi/移动数据隔离时仅更新当前网络侧，否则更新统一默认播放音质；绝不影响默认下载音质）。
     */
    fun saveActivePlaybackQualityLevel(level: QualityLevel, isWifi: Boolean = isWifiConnected()) {
        if (isNetworkQualityIsolationEnabled()) {
            if (isWifi) {
                saveWifiQualityLevel(level)
            } else {
                saveCellularQualityLevel(level)
            }
        } else {
            saveQualityLevel(level)
        }
    }

    fun getSpecialQualityFallbackTarget(): QualityLevel {
        val raw = prefs.getString(KEY_SPECIAL_QUALITY_FALLBACK, QualityLevel.DEFAULT_SPECIAL_FALLBACK.value)
        val parsed = QualityLevel.fromValueOrNull(raw)
        return if (parsed != null && parsed in QualityLevel.SPECIAL_FALLBACK_OPTIONS) {
            parsed
        } else {
            QualityLevel.DEFAULT_SPECIAL_FALLBACK
        }
    }

    fun saveSpecialQualityFallbackTarget(level: QualityLevel) {
        val normalized = if (level in QualityLevel.SPECIAL_FALLBACK_OPTIONS) {
            level
        } else {
            QualityLevel.DEFAULT_SPECIAL_FALLBACK
        }
        prefs.edit().putString(KEY_SPECIAL_QUALITY_FALLBACK, normalized.value).apply()
        _specialQualityFallbackState.value = normalized
    }

    fun getDownloadQualityLevel(): QualityLevel {
        val value = prefs.getString(KEY_DOWNLOAD_QUALITY, QualityLevel.EXHIGH.value) ?: QualityLevel.EXHIGH.value
        return QualityLevel.fromValue(value)
    }

    fun getEffectiveDownloadQualityLevel(): QualityLevel {
        return clampQualityByVipTier(getDownloadQualityLevel())
    }

    fun saveDownloadQualityLevel(level: QualityLevel) {
        prefs.edit().putString(KEY_DOWNLOAD_QUALITY, level.value).apply()
        _downloadQualityState.value = level
    }

    fun isAutoDownloadOnFavoriteEnabled(): Boolean {
        return prefs.getBoolean(KEY_AUTO_DOWNLOAD_ON_FAVORITE, false)
    }

    fun setAutoDownloadOnFavoriteEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_DOWNLOAD_ON_FAVORITE, enabled).apply()
        _autoDownloadOnFavoriteState.value = enabled
    }

    fun isAutoDownloadWifiOnlyEnabled(): Boolean {
        return prefs.getBoolean(KEY_AUTO_DOWNLOAD_WIFI_ONLY, true)
    }

    fun setAutoDownloadWifiOnlyEnabled(wifiOnly: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_DOWNLOAD_WIFI_ONLY, wifiOnly).apply()
        _autoDownloadWifiOnlyState.value = wifiOnly
    }

    fun getDownloadPath(): String {
        val raw = prefs.getString(KEY_DOWNLOAD_PATH, null)
        return normalizeDownloadPath(raw)
    }

    fun saveDownloadPath(path: String) {
        val normalized = normalizeDownloadPath(path)
        prefs.edit().putString(KEY_DOWNLOAD_PATH, normalized).apply()
        _downloadPathState.value = normalized
    }

    fun resetDownloadPath() {
        saveDownloadPath(DEFAULT_DOWNLOAD_PATH)
    }

    private fun clampQualityByVipTier(saved: QualityLevel): QualityLevel {
        val vipTier = if (isLoggedIn()) (getUserProfile()?.vipTier ?: VipTier.NONE) else VipTier.NONE
        if (saved.requiredVipTier.level > vipTier.level) {
            return when (vipTier) {
                VipTier.SVIP -> QualityLevel.JYMASTER
                VipTier.VIP -> QualityLevel.JYEFFECT
                VipTier.NONE -> QualityLevel.EXHIGH
            }
        }
        return saved
    }

    fun getUserProfile(): UserProfile? {
        val jsonStr = prefs.getString(KEY_USER_PROFILE, null) ?: return null
        return try {
            val decoded = json.decodeFromString<UserProfile>(jsonStr)
            val hasVersion = jsonStr.contains("\"entitlementVersion\"")
            if (!hasVersion || decoded.entitlementVersion < UserProfile.CURRENT_ENTITLEMENT_VERSION) {
                decoded.copy(isSvip = false, entitlementVersion = 1)
            } else {
                decoded
            }
        } catch (_: Exception) {
            null
        }
    }

    fun saveUserProfile(profile: UserProfile) {
        try {
            val jsonStr = json.encodeToString(profile)
            prefs.edit().putString(KEY_USER_PROFILE, jsonStr).apply()
            _userProfileState.value = profile
        } catch (_: Exception) {}
    }

    fun getGuestProfile(): UserProfile {
        val jsonStr = prefs.getString(KEY_GUEST_PROFILE, null) ?: return defaultGuestProfile()
        return try {
            val decoded = json.decodeFromString<UserProfile>(jsonStr)
            decoded.copy(
                userId = 0L,
                nickname = decoded.nickname.ifBlank { DEFAULT_GUEST_NICKNAME },
                gender = UserProfileValidator.normalizeGender(decoded.gender)
            )
        } catch (_: Exception) {
            defaultGuestProfile()
        }
    }

    fun saveGuestProfile(profile: UserProfile) {
        val sanitized = profile.copy(
            userId = 0L,
            nickname = profile.nickname.ifBlank { DEFAULT_GUEST_NICKNAME },
            gender = UserProfileValidator.normalizeGender(profile.gender)
        )
        try {
            val jsonStr = json.encodeToString(sanitized)
            prefs.edit().putString(KEY_GUEST_PROFILE, jsonStr).apply()
            _guestProfileState.value = sanitized
        } catch (_: Exception) {}
    }

    fun updateGuestProfile(
        nickname: String? = null,
        signature: String? = null,
        gender: Int? = null,
        avatarPath: String? = null
    ): UserProfile {
        val current = getGuestProfile()
        val updated = current.copy(
            userId = 0L,
            nickname = nickname?.takeIf { it.isNotBlank() } ?: current.nickname,
            signature = signature ?: current.signature,
            gender = gender?.let { UserProfileValidator.normalizeGender(it) } ?: current.gender,
            avatarUrl = avatarPath ?: current.avatarUrl
        )
        saveGuestProfile(updated)
        return updated
    }

    fun saveGuestAvatarBytes(jpegBytes: ByteArray): String? {
        if (jpegBytes.isEmpty()) return null
        return try {
            val targetFile = File(context.filesDir, GUEST_AVATAR_FILENAME)
            targetFile.writeBytes(jpegBytes)
            val savedPath = targetFile.absolutePath
            updateGuestProfile(avatarPath = savedPath)
            savedPath
        } catch (_: Exception) {
            null
        }
    }

    fun resetGuestAvatar(): UserProfile {
        runCatching {
            val targetFile = File(context.filesDir, GUEST_AVATAR_FILENAME)
            if (targetFile.exists()) targetFile.delete()
        }
        return updateGuestProfile(avatarPath = "")
    }

    fun getActiveProfile(): UserProfile {
        return if (isLoggedIn()) {
            getUserProfile() ?: getGuestProfile()
        } else {
            getGuestProfile()
        }
    }

    fun getApiBaseUrl(): String {
        val saved = prefs.getString(KEY_API_BASE_URL, null)
        return if (saved.isNullOrBlank()) DEFAULT_API_BASE_URL else saved
    }

    fun saveApiBaseUrl(url: String) {
        val trimmed = url.trim().removeSuffix("/")
        val toSave = if (trimmed.isBlank() || trimmed == DEFAULT_API_BASE_URL) DEFAULT_API_BASE_URL else trimmed
        prefs.edit().putString(KEY_API_BASE_URL, toSave).apply()
        _apiBaseUrlState.value = toSave
    }

    fun getHomepageMode(): HomepageMode {
        val value = prefs.getString(KEY_HOMEPAGE_MODE, HomepageMode.APP_LIKE.value) ?: HomepageMode.APP_LIKE.value
        return HomepageMode.fromValue(value)
    }

    fun saveHomepageMode(mode: HomepageMode) {
        prefs.edit().putString(KEY_HOMEPAGE_MODE, mode.value).apply()
        _homepageModeState.value = mode
    }

    // ── MV 清晰度与动态背景清晰度分离策略 ──────────────────────────────────────

    fun isMvNetworkResolutionIsolationEnabled(): Boolean {
        return prefs.getBoolean(KEY_MV_NETWORK_RESOLUTION_ISOLATION, false)
    }

    fun setMvNetworkResolutionIsolationEnabled(enabled: Boolean) {
        val editor = prefs.edit().putBoolean(KEY_MV_NETWORK_RESOLUTION_ISOLATION, enabled)
        if (enabled && !prefs.contains(KEY_MV_WIFI_RESOLUTION)) {
            val currentUnified = getMvResolution()
            editor.putInt(KEY_MV_WIFI_RESOLUTION, currentUnified.value)
            _mvWifiResolutionState.value = currentUnified
        }
        editor.apply()
        _mvNetworkResolutionIsolationState.value = enabled
    }

    fun getMvResolution(): MvResolution {
        return MvResolution.fromValue(prefs.getInt(KEY_MV_RESOLUTION, MvResolution.P1080.value))
    }

    fun saveMvResolution(resolution: MvResolution) {
        prefs.edit().putInt(KEY_MV_RESOLUTION, resolution.value).apply()
        _mvResolutionState.value = resolution
    }

    fun getMvWifiResolution(): MvResolution {
        return if (prefs.contains(KEY_MV_WIFI_RESOLUTION)) {
            MvResolution.fromValue(prefs.getInt(KEY_MV_WIFI_RESOLUTION, MvResolution.P1080.value))
        } else {
            getMvResolution()
        }
    }

    fun saveMvWifiResolution(resolution: MvResolution) {
        prefs.edit().putInt(KEY_MV_WIFI_RESOLUTION, resolution.value).apply()
        _mvWifiResolutionState.value = resolution
    }

    fun getMvCellularResolution(): MvResolution {
        return MvResolution.fromValue(prefs.getInt(KEY_MV_CELLULAR_RESOLUTION, MvResolution.P720.value))
    }

    fun saveMvCellularResolution(resolution: MvResolution) {
        prefs.edit().putInt(KEY_MV_CELLULAR_RESOLUTION, resolution.value).apply()
        _mvCellularResolutionState.value = resolution
    }

    fun getActiveMvResolution(isWifi: Boolean = isWifiConnected()): MvResolution {
        return if (isMvNetworkResolutionIsolationEnabled()) {
            if (isWifi) getMvWifiResolution() else getMvCellularResolution()
        } else {
            getMvResolution()
        }
    }

    fun saveActiveMvResolution(resolution: MvResolution, isWifi: Boolean = isWifiConnected()) {
        if (isMvNetworkResolutionIsolationEnabled()) {
            if (isWifi) saveMvWifiResolution(resolution) else saveMvCellularResolution(resolution)
        } else {
            saveMvResolution(resolution)
        }
    }

    fun isBgVideoResolutionSeparated(): Boolean {
        return prefs.getBoolean(KEY_BG_VIDEO_RESOLUTION_SEPARATED, false)
    }

    fun setBgVideoResolutionSeparated(separated: Boolean) {
        prefs.edit().putBoolean(KEY_BG_VIDEO_RESOLUTION_SEPARATED, separated).apply()
        _bgVideoResolutionSeparatedState.value = separated
    }

    fun getBgVideoResolution(): MvResolution {
        return MvResolution.fromValue(prefs.getInt(KEY_BG_VIDEO_RESOLUTION, MvResolution.P720.value))
    }

    fun saveBgVideoResolution(resolution: MvResolution) {
        prefs.edit().putInt(KEY_BG_VIDEO_RESOLUTION, resolution.value).apply()
        _bgVideoResolutionState.value = resolution
    }

    fun getBgVideoWifiResolution(): MvResolution {
        return if (prefs.contains(KEY_BG_VIDEO_WIFI_RESOLUTION)) {
            MvResolution.fromValue(prefs.getInt(KEY_BG_VIDEO_WIFI_RESOLUTION, MvResolution.P720.value))
        } else {
            getBgVideoResolution()
        }
    }

    fun saveBgVideoWifiResolution(resolution: MvResolution) {
        prefs.edit().putInt(KEY_BG_VIDEO_WIFI_RESOLUTION, resolution.value).apply()
        _bgVideoWifiResolutionState.value = resolution
    }

    fun getBgVideoCellularResolution(): MvResolution {
        return MvResolution.fromValue(prefs.getInt(KEY_BG_VIDEO_CELLULAR_RESOLUTION, MvResolution.P480.value))
    }

    fun saveBgVideoCellularResolution(resolution: MvResolution) {
        prefs.edit().putInt(KEY_BG_VIDEO_CELLULAR_RESOLUTION, resolution.value).apply()
        _bgVideoCellularResolutionState.value = resolution
    }

    fun getActiveDynamicBgResolution(isWifi: Boolean = isWifiConnected()): MvResolution {
        if (!isBgVideoResolutionSeparated()) {
            return getActiveMvResolution(isWifi)
        }
        return if (isMvNetworkResolutionIsolationEnabled()) {
            if (isWifi) getBgVideoWifiResolution() else getBgVideoCellularResolution()
        } else {
            getBgVideoResolution()
        }
    }

    fun getVideoCacheMaxMb(): Int {
        return prefs.getInt(KEY_VIDEO_CACHE_MAX_MB, VideoCacheManager.DEFAULT_CACHE_MAX_MB)
            .coerceIn(50, 2048)
    }

    fun saveVideoCacheMaxMb(mb: Int) {
        val clamped = mb.coerceIn(50, 2048)
        prefs.edit().putInt(KEY_VIDEO_CACHE_MAX_MB, clamped).apply()
        _videoCacheMaxMbState.value = clamped
    }

    fun isMvAutoResumeMusicOnExitEnabled(): Boolean {
        return prefs.getBoolean(KEY_MV_AUTO_RESUME_MUSIC_ON_EXIT, true)
    }

    fun setMvAutoResumeMusicOnExitEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_MV_AUTO_RESUME_MUSIC_ON_EXIT, enabled).apply()
        _mvAutoResumeMusicOnExitState.value = enabled
    }

    companion object {
        private const val PREF_NAME = "ncm_user_session"
        private const val KEY_COOKIE = "user_cookie"
        private const val KEY_QUALITY = "preferred_quality"
        private const val KEY_NETWORK_QUALITY_ISOLATION = "playback_network_quality_isolation"
        private const val KEY_WIFI_QUALITY = "preferred_wifi_quality"
        private const val KEY_CELLULAR_QUALITY = "preferred_cellular_quality"
        private const val KEY_SPECIAL_QUALITY_FALLBACK = "special_quality_fallback_target"
        private const val KEY_DOWNLOAD_QUALITY = "preferred_download_quality"
        private const val KEY_AUTO_DOWNLOAD_ON_FAVORITE = "auto_download_on_favorite"
        private const val KEY_AUTO_DOWNLOAD_WIFI_ONLY = "auto_download_wifi_only"
        private const val KEY_DOWNLOAD_PATH = "download_directory_path"
        private const val KEY_USER_PROFILE = "user_profile"
        private const val KEY_GUEST_PROFILE = "guest_user_profile"
        private const val KEY_API_BASE_URL = "api_base_url"
        private const val KEY_HOMEPAGE_MODE = "homepage_mode"
        private const val KEY_MV_NETWORK_RESOLUTION_ISOLATION = "mv_network_resolution_isolation"
        private const val KEY_MV_RESOLUTION = "mv_resolution"
        private const val KEY_MV_WIFI_RESOLUTION = "mv_wifi_resolution"
        private const val KEY_MV_CELLULAR_RESOLUTION = "mv_cellular_resolution"
        private const val KEY_BG_VIDEO_RESOLUTION_SEPARATED = "bg_video_resolution_separated"
        private const val KEY_BG_VIDEO_RESOLUTION = "bg_video_resolution"
        private const val KEY_BG_VIDEO_WIFI_RESOLUTION = "bg_video_wifi_resolution"
        private const val KEY_BG_VIDEO_CELLULAR_RESOLUTION = "bg_video_cellular_resolution"
        private const val KEY_VIDEO_CACHE_MAX_MB = "video_cache_max_mb"
        private const val KEY_MV_AUTO_RESUME_MUSIC_ON_EXIT = "mv_auto_resume_music_on_exit"
        const val DEFAULT_API_BASE_URL = "https://interface.music.163.com"
        const val DEFAULT_DOWNLOAD_PATH = "/storage/emulated/0/Download/netease/cloudmusic/Music/"
        const val GUEST_AVATAR_FILENAME = "guest_avatar.jpg"
        const val DEFAULT_GUEST_NICKNAME = "Ame User"
        const val DEFAULT_GUEST_SIGNATURE = "还没登录网易云哦~ 昇天"

        fun defaultGuestProfile(): UserProfile = UserProfile(
            userId = 0L,
            nickname = DEFAULT_GUEST_NICKNAME,
            avatarUrl = "",
            vipType = 0,
            signature = DEFAULT_GUEST_SIGNATURE,
            gender = UserProfile.GENDER_SECRET
        )

        fun normalizeDownloadPath(raw: String?): String {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return DEFAULT_DOWNLOAD_PATH
            if (trimmed.startsWith("content://", ignoreCase = true)) {
                return trimmed
            }
            val normalizedSlashes = trimmed.replace('\\', '/')
            return if (normalizedSlashes.endsWith('/')) normalizedSlashes else "$normalizedSlashes/"
        }

        fun formatDownloadPathForDisplay(rawPath: String): String {
            val normalized = normalizeDownloadPath(rawPath)
            if (!normalized.startsWith("content://", ignoreCase = true)) {
                return normalized
            }
            val decoded = runCatching { android.net.Uri.decode(normalized) }.getOrDefault(normalized)
            val treePart = decoded.substringAfter("/tree/", "")
            if (treePart.startsWith("primary:")) {
                val rel = treePart.removePrefix("primary:").trim('/')
                return if (rel.isEmpty()) "/storage/emulated/0/" else "/storage/emulated/0/$rel/"
            }
            if (treePart.contains(':')) {
                val vol = treePart.substringBefore(':')
                val rel = treePart.substringAfter(':').trim('/')
                return if (rel.isEmpty()) "/storage/$vol/" else "/storage/$vol/$rel/"
            }
            return normalized
        }

        /**
         * 净化 Cookie 字符串：只保留合法的名值对 (key=value)，彻底过滤 Path, Max-Age, Expires 等服务端指令
         */
        fun cleanCookieString(rawCookie: String): String {
            if (rawCookie.isBlank()) return ""
            val ignoredAttributes = setOf(
                "expires", "max-age", "domain", "path", "samesite", "httponly", "secure", "priority"
            )
            val validPairs = mutableMapOf<String, String>()
            val segments = rawCookie.split(Regex("[;\\r\\n]+"))
            for (segment in segments) {
                val trimmed = segment.trim()
                if (trimmed.isEmpty()) continue
                val parts = trimmed.split("=", limit = 2)
                if (parts.size == 2) {
                    val key = parts[0].trim()
                    val value = parts[1].trim()
                    if (key.isNotEmpty() && !ignoredAttributes.contains(key.lowercase())) {
                        validPairs[key] = value
                    }
                }
            }
            return validPairs.entries.joinToString("; ") { "${it.key}=${it.value}" }
        }
    }
}
