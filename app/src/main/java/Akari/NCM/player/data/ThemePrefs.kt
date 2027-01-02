package Akari.NCM.player.data

import Akari.NCM.player.core.UsbDeviceDetails
import android.content.Context
import org.json.JSONObject
import android.content.SharedPreferences
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.log10

enum class LoudnessOffsetMode(val key: String, val label: String) {
    VOLUME_PERCENT("volume_percent", "音量百分比"),
    TARGET_DB("target_db", "响度目标值");

    companion object {
        fun fromKey(key: String?): LoudnessOffsetMode {
            return entries.firstOrNull { it.key == key } ?: VOLUME_PERCENT
        }
    }
}

enum class UsbAttenuationMatchMode(val key: String, val label: String) {
    GLOBAL("global", "所有 USB 设备统一"),
    BY_UID("by_uid", "按设备 UID (VID:PID)"),
    BY_NAME("by_name", "按设备名称");

    companion object {
        fun fromKey(key: String?): UsbAttenuationMatchMode {
            return entries.firstOrNull { it.key == key } ?: BY_UID
        }
    }
}

enum class PlayerBackgroundMode(val key: String, val label: String) {
    SOLID_THEME("solid_theme", "纯主题色"),
    BLUR_COVER("blur_cover", "专辑封面模糊"),
    DYNAMIC_VIDEO("dynamic_video", "动态视频背景");

    companion object {
        fun fromKey(key: String?): PlayerBackgroundMode {
            return entries.firstOrNull { it.key == key } ?: BLUR_COVER
        }
    }
}

enum class DynamicBgFillMode(val key: String, val label: String) {
    CROP_FILL("crop_fill", "全屏铺满（裁切）"),
    FIT_WITH_BLUR("fit_with_blur", "完整画面（模糊衬底）");

    companion object {
        fun fromKey(key: String?): DynamicBgFillMode {
            return entries.firstOrNull { it.key == key } ?: CROP_FILL
        }
    }
}

enum class DynamicBgSourcePriority(val key: String, val label: String) {
    DYNAMIC_COVER_THEN_MV("cover_then_mv", "优先动态封面，无则回退 MV"),
    DYNAMIC_COVER_ONLY("cover_only", "仅使用动态封面"),
    MV_ONLY("mv_only", "仅使用官方 MV");

    companion object {
        fun fromKey(key: String?): DynamicBgSourcePriority {
            return entries.firstOrNull { it.key == key } ?: DYNAMIC_COVER_THEN_MV
        }
    }
}

enum class FloatingLyricAlignment(val key: String, val label: String) {
    START("start", "左对齐"),
    CENTER("center", "居中"),
    END("end", "右对齐");

    companion object {
        fun fromKey(key: String?): FloatingLyricAlignment {
            return entries.firstOrNull { it.key == key } ?: CENTER
        }
    }
}

object ThemePrefs {
    private const val NAME = "ame_theme_prefs"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_USE_MONET_COLORS = "use_monet_colors"
    private const val KEY_COLOR_VARIANT = "color_variant"
    private const val KEY_CONTRAST_LEVEL = "contrast_level"
    private const val KEY_USE_MATERIAL_BG = "use_material_bg"
    private const val KEY_GLASMIO_ENABLED = "glasmio_enabled"
    private const val KEY_PLAYER_BLUR_COVER_BG = "player_blur_cover_bg"
    private const val KEY_CUSTOM_ACCENT_COLOR = "custom_accent_color"
    private const val KEY_CUSTOM_LIGHT_BG_COLOR = "custom_light_bg_color"
    private const val KEY_CUSTOM_DARK_BG_COLOR = "custom_dark_bg_color"
    private const val KEY_CUSTOM_ACCENT_H = "custom_accent_h"
    private const val KEY_CUSTOM_ACCENT_S = "custom_accent_s"
    private const val KEY_CUSTOM_ACCENT_L = "custom_accent_l"
    private const val KEY_CUSTOM_BG_H = "custom_bg_h"
    private const val KEY_CUSTOM_BG_S = "custom_bg_s"
    private const val KEY_CUSTOM_BG_L = "custom_bg_l"
    private const val KEY_GRID_COLUMNS = "settings_grid_columns"
    private const val KEY_SHOW_MATCH_STATUS = "show_match_status"
    private const val KEY_LIVE_ISLAND_ENABLED = "live_island_enabled"
    private const val KEY_PLAYBACK_REPEAT_MODE = "playback_repeat_mode"
    private const val KEY_PLAYBACK_SHUFFLE_ENABLED = "playback_shuffle_enabled"
    private const val KEY_SHUFFLE_QUEUE_SHOW_ACTUAL_ORDER = "shuffle_queue_show_actual_order"
    private const val KEY_SHUFFLE_QUEUE_USE_ORIGINAL_ORDER = "shuffle_queue_use_original_order"
    private const val KEY_VOLUME_NORMALIZATION_ENABLED = "volume_normalization_enabled"
    private const val KEY_TARGET_LOUDNESS_LUFS = "target_loudness_lufs"
    private const val KEY_LOUDNESS_PEAK_LIMIT_ENABLED = "loudness_peak_limit_enabled"
    private const val KEY_LOUDNESS_NEGATIVE_GAIN_ONLY = "loudness_negative_gain_only"
    private const val KEY_LOUDNESS_OFFSET_MODE = "loudness_offset_mode"
    private const val KEY_LOUDNESS_OFFSET_PERCENT = "loudness_offset_percent"
    private const val KEY_LOUDNESS_OFFSET_TENTHS_DB = "loudness_offset_tenths_db"

    const val LOUDNESS_OFFSET_PERCENT_MIN = 80
    const val LOUDNESS_OFFSET_PERCENT_MAX = 125
    const val LOUDNESS_OFFSET_PERCENT_DEFAULT = 100
    const val LOUDNESS_OFFSET_TENTHS_DB_MIN = -25
    const val LOUDNESS_OFFSET_TENTHS_DB_MAX = 25
    const val LOUDNESS_OFFSET_TENTHS_DB_DEFAULT = 0
    private const val KEY_LOUDNESS_PREFETCH_COUNT = "loudness_prefetch_count"

    const val LOUDNESS_PREFETCH_COUNT_MIN = 0
    const val LOUDNESS_PREFETCH_COUNT_MAX = 20
    const val LOUDNESS_PREFETCH_COUNT_DEFAULT = 3
    private const val KEY_USB_EXCLUSIVE_MODE = "usb_exclusive_mode"
    private const val KEY_KEEP_PLAYING_ON_TASK_REMOVED = "keep_playing_on_task_removed"
    private const val KEY_USB_PRE_ATTENUATION_ENABLED = "usb_pre_attenuation_enabled"
    private const val KEY_USB_ATTENUATION_MATCH_MODE = "usb_attenuation_match_mode"
    private const val KEY_USB_DEFAULT_ATTENUATION_DB = "usb_default_attenuation_db"
    private const val KEY_USB_DEVICE_ATTENUATION_MAP_JSON = "usb_device_attenuation_map_json"
    const val USB_ATTENUATION_DB_MIN = -24.0f
    const val USB_ATTENUATION_DB_MAX = 0.0f
    const val USB_ATTENUATION_DB_DEFAULT = 0.0f
    private const val KEY_PLAYBACK_FADE_ENABLED = "playback_fade_enabled"
    private const val KEY_PLAYBACK_FADE_DURATION_MS = "playback_fade_duration_ms"
    private const val KEY_UPDATE_CHANNEL = "update_channel"
    private const val KEY_AUTO_CHECK_UPDATE = "auto_check_update"
    private const val KEY_LAST_PLAYBACK_PLAYLIST_JSON = "last_playback_playlist_json"
    private const val KEY_LAST_PLAYBACK_INDEX = "last_playback_index"
    private const val KEY_LAST_PLAYBACK_SOURCE_TYPE = "last_playback_source_type"
    private const val KEY_LYRIC_SHOW_TRANSLATION = "lyric_show_translation"
    private const val KEY_LYRIC_SHOW_ROMAJI = "lyric_show_romaji"
        private const val KEY_NETEASE_SCROBBLE_ENABLED = "netease_scrobble_enabled"
    private const val KEY_PLAYER_BACKGROUND_MODE = "player_background_mode"
    private const val KEY_DYNAMIC_BG_FILL_MODE = "dynamic_bg_fill_mode"
    private const val KEY_DYNAMIC_BG_SOURCE_PRIORITY = "dynamic_bg_source_priority"
    private const val KEY_DYNAMIC_BG_ALLOW_CELLULAR = "dynamic_bg_allow_cellular"

    // ── 桌面歌词悬浮窗配置键 ──
    private const val KEY_FLOATING_LYRIC_ENABLED = "floating_lyric_enabled"
    private const val KEY_FLOATING_LYRIC_LOCKED = "floating_lyric_locked"
    private const val KEY_FLOATING_LYRIC_EXPANDED = "floating_lyric_expanded"
    private const val KEY_FLOATING_LYRIC_FONT_SIZE_SP = "floating_lyric_font_size_sp"
    private const val KEY_FLOATING_LYRIC_FONT_WEIGHT = "floating_lyric_font_weight"
    private const val KEY_FLOATING_LYRIC_STROKE_ENABLED = "floating_lyric_stroke_enabled"
    private const val KEY_FLOATING_LYRIC_STROKE_WIDTH_DP = "floating_lyric_stroke_width_dp"
    private const val KEY_FLOATING_LYRIC_BG_ALPHA = "floating_lyric_bg_alpha"
    private const val KEY_FLOATING_LYRIC_TEXT_ALIGNMENT = "floating_lyric_text_alignment"
    private const val KEY_FLOATING_LYRIC_SHOW_TRANSLATION = "floating_lyric_show_translation"
    private const val KEY_FLOATING_LYRIC_SHOW_ROMAJI = "floating_lyric_show_romaji"
    private const val KEY_FLOATING_LYRIC_FOLLOW_COVER_COLOR = "floating_lyric_follow_cover_color"
    private const val KEY_FLOATING_LYRIC_CUSTOM_ACTIVE_COLOR = "floating_lyric_custom_active_color"
    private const val KEY_FLOATING_LYRIC_CUSTOM_INACTIVE_COLOR = "floating_lyric_custom_inactive_color"
    private const val KEY_FLOATING_LYRIC_CUSTOM_STROKE_COLOR = "floating_lyric_custom_stroke_color"
    private const val KEY_FLOATING_LYRIC_PORTRAIT_Y_FRACTION = "floating_lyric_portrait_y_fraction"
    private const val KEY_FLOATING_LYRIC_LANDSCAPE_Y_FRACTION = "floating_lyric_landscape_y_fraction"
    private const val KEY_FLOATING_LYRIC_COMPACT_WIDTH_DP = "floating_lyric_compact_width_dp"
    private const val KEY_FLOATING_LYRIC_COMPACT_HEIGHT_DP = "floating_lyric_compact_height_dp"
    private const val KEY_FLOATING_LYRIC_EXPANDED_HEIGHT_DP = "floating_lyric_expanded_height_dp"
    private const val KEY_FLOATING_LYRIC_AUTO_HIDE_ON_PAUSE = "floating_lyric_auto_hide_on_pause"
    private const val KEY_FLOATING_LYRIC_AUTO_HIDE_IN_PLAYER = "floating_lyric_auto_hide_in_player_screen" 

    const val DEFAULT_LYRIC_SHOW_TRANSLATION = true
    const val DEFAULT_LYRIC_SHOW_ROMAJI = false

    const val THEME_SYSTEM = "system"
    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"

    private lateinit var prefs: SharedPreferences

    private val _themeFlow = MutableStateFlow(THEME_SYSTEM)
    val themeFlow: StateFlow<String> = _themeFlow.asStateFlow()

    const val DEFAULT_ACCENT_COLOR: Long = 0xFF6750A4
    const val DEFAULT_LIGHT_BG_COLOR: Long = 0xFFFFFBFF
    const val DEFAULT_DARK_BG_COLOR: Long = 0xFF1C1B1F

    private val _monetFlow = MutableStateFlow(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
    val monetFlow: StateFlow<Boolean> = _monetFlow.asStateFlow()

    private val _colorVariantFlow = MutableStateFlow(ColorVariant.EXPRESSIVE)
    val colorVariantFlow: StateFlow<ColorVariant> = _colorVariantFlow.asStateFlow()

    private val _contrastLevelFlow = MutableStateFlow(ContrastLevel.STANDARD)
    val contrastLevelFlow: StateFlow<ContrastLevel> = _contrastLevelFlow.asStateFlow()

    private val _useMaterialBgFlow = MutableStateFlow(true)
    val useMaterialBgFlow: StateFlow<Boolean> = _useMaterialBgFlow.asStateFlow()

    private val _glasmioEnabledFlow = MutableStateFlow(false)
    val glasmioEnabledFlow: StateFlow<Boolean> = _glasmioEnabledFlow.asStateFlow()

    private val _playerBlurCoverBgFlow = MutableStateFlow(true)
    val playerBlurCoverBgFlow: StateFlow<Boolean> = _playerBlurCoverBgFlow.asStateFlow()

    private val _accentColorFlow = MutableStateFlow(DEFAULT_ACCENT_COLOR)
    val accentColorFlow: StateFlow<Long> = _accentColorFlow.asStateFlow()

    private val _lightBgColorFlow = MutableStateFlow(DEFAULT_LIGHT_BG_COLOR)
    val lightBgColorFlow: StateFlow<Long> = _lightBgColorFlow.asStateFlow()

    private val _darkBgColorFlow = MutableStateFlow(DEFAULT_DARK_BG_COLOR)
    val darkBgColorFlow: StateFlow<Long> = _darkBgColorFlow.asStateFlow()

    private val _accentHFlow = MutableStateFlow(256f)
    val accentHFlow: StateFlow<Float> = _accentHFlow.asStateFlow()

    private val _accentSFlow = MutableStateFlow(34f)
    val accentSFlow: StateFlow<Float> = _accentSFlow.asStateFlow()

    private val _accentLFlow = MutableStateFlow(48f)
    val accentLFlow: StateFlow<Float> = _accentLFlow.asStateFlow()

    private val _bgHFlow = MutableStateFlow(0f)
    val bgHFlow: StateFlow<Float> = _bgHFlow.asStateFlow()

    private val _bgSFlow = MutableStateFlow(0f)
    val bgSFlow: StateFlow<Float> = _bgSFlow.asStateFlow()

    private val _bgLFlow = MutableStateFlow(98f)
    val bgLFlow: StateFlow<Float> = _bgLFlow.asStateFlow()

    private val _gridColumnsFlow = MutableStateFlow(2)
    val gridColumnsFlow: StateFlow<Int> = _gridColumnsFlow.asStateFlow()

    private val _showMatchStatusFlow = MutableStateFlow(false)
    val showMatchStatusFlow: StateFlow<Boolean> = _showMatchStatusFlow.asStateFlow()

    private val _liveIslandEnabledFlow = MutableStateFlow(false)
    val liveIslandEnabledFlow: StateFlow<Boolean> = _liveIslandEnabledFlow.asStateFlow()

    private val _volumeNormalizationFlow = MutableStateFlow(true)
    val volumeNormalizationFlow: StateFlow<Boolean> = _volumeNormalizationFlow.asStateFlow()

    private val _targetLoudnessFlow = MutableStateFlow(-14.0f)
    val targetLoudnessFlow: StateFlow<Float> = _targetLoudnessFlow.asStateFlow()

    private val _loudnessPeakLimitFlow = MutableStateFlow(true)
    val loudnessPeakLimitFlow: StateFlow<Boolean> = _loudnessPeakLimitFlow.asStateFlow()

    private val _loudnessNegativeGainOnlyFlow = MutableStateFlow(false)
    val loudnessNegativeGainOnlyFlow: StateFlow<Boolean> = _loudnessNegativeGainOnlyFlow.asStateFlow()

    private val _loudnessOffsetModeFlow = MutableStateFlow(LoudnessOffsetMode.VOLUME_PERCENT)
    val loudnessOffsetModeFlow: StateFlow<LoudnessOffsetMode> = _loudnessOffsetModeFlow.asStateFlow()

    private val _loudnessOffsetPercentFlow = MutableStateFlow(LOUDNESS_OFFSET_PERCENT_DEFAULT)
    val loudnessOffsetPercentFlow: StateFlow<Int> = _loudnessOffsetPercentFlow.asStateFlow()

    private val _loudnessOffsetTenthsDbFlow = MutableStateFlow(LOUDNESS_OFFSET_TENTHS_DB_DEFAULT)
    val loudnessOffsetTenthsDbFlow: StateFlow<Int> = _loudnessOffsetTenthsDbFlow.asStateFlow()

    private val _loudnessPrefetchCountFlow = MutableStateFlow(LOUDNESS_PREFETCH_COUNT_DEFAULT)
    val loudnessPrefetchCountFlow: StateFlow<Int> = _loudnessPrefetchCountFlow.asStateFlow()

    private val _usbExclusiveModeFlow = MutableStateFlow(false)
    val usbExclusiveModeFlow: StateFlow<Boolean> = _usbExclusiveModeFlow.asStateFlow()

    private val _keepPlayingOnTaskRemovedFlow = MutableStateFlow(true)
    val keepPlayingOnTaskRemovedFlow: StateFlow<Boolean> = _keepPlayingOnTaskRemovedFlow.asStateFlow()

    private val _usbPreAttenuationEnabledFlow = MutableStateFlow(false)
    val usbPreAttenuationEnabledFlow: StateFlow<Boolean> = _usbPreAttenuationEnabledFlow.asStateFlow()

    private val _usbAttenuationMatchModeFlow = MutableStateFlow(UsbAttenuationMatchMode.BY_UID)
    val usbAttenuationMatchModeFlow: StateFlow<UsbAttenuationMatchMode> = _usbAttenuationMatchModeFlow.asStateFlow()

    private val _usbDefaultAttenuationDbFlow = MutableStateFlow(USB_ATTENUATION_DB_DEFAULT)
    val usbDefaultAttenuationDbFlow: StateFlow<Float> = _usbDefaultAttenuationDbFlow.asStateFlow()

    private val _usbDeviceAttenuationMapFlow = MutableStateFlow<Map<String, Float>>(emptyMap())
    val usbDeviceAttenuationMapFlow: StateFlow<Map<String, Float>> = _usbDeviceAttenuationMapFlow.asStateFlow()

    private val _playbackFadeEnabledFlow = MutableStateFlow(true)
    val playbackFadeEnabledFlow: StateFlow<Boolean> = _playbackFadeEnabledFlow.asStateFlow()

    private val _playbackFadeDurationMsFlow = MutableStateFlow(750)
    val playbackFadeDurationMsFlow: StateFlow<Int> = _playbackFadeDurationMsFlow.asStateFlow()

    private val _updateChannelFlow = MutableStateFlow(UpdateChannel.RELEASE)
    val updateChannelFlow: StateFlow<UpdateChannel> = _updateChannelFlow.asStateFlow()

    private val _autoCheckUpdateFlow = MutableStateFlow(true)
    val autoCheckUpdateFlow: StateFlow<Boolean> = _autoCheckUpdateFlow.asStateFlow()

    private val _shuffleQueueUseOriginalOrderFlow = MutableStateFlow(false)
    val shuffleQueueUseOriginalOrderFlow: StateFlow<Boolean> = _shuffleQueueUseOriginalOrderFlow.asStateFlow()

    private val _neteaseScrobbleEnabledFlow = MutableStateFlow(false)
    val neteaseScrobbleEnabledFlow: StateFlow<Boolean> = _neteaseScrobbleEnabledFlow.asStateFlow()

    private val _lyricShowTranslationFlow = MutableStateFlow(DEFAULT_LYRIC_SHOW_TRANSLATION)
    val lyricShowTranslationFlow: StateFlow<Boolean> = _lyricShowTranslationFlow.asStateFlow()

    private val _lyricShowRomajiFlow = MutableStateFlow(DEFAULT_LYRIC_SHOW_ROMAJI)
    val lyricShowRomajiFlow: StateFlow<Boolean> = _lyricShowRomajiFlow.asStateFlow()

    private val _playerBackgroundModeFlow = MutableStateFlow(PlayerBackgroundMode.BLUR_COVER)
    val playerBackgroundModeFlow: StateFlow<PlayerBackgroundMode> = _playerBackgroundModeFlow.asStateFlow()

    private val _dynamicBgFillModeFlow = MutableStateFlow(DynamicBgFillMode.CROP_FILL)
    val dynamicBgFillModeFlow: StateFlow<DynamicBgFillMode> = _dynamicBgFillModeFlow.asStateFlow()

    private val _dynamicBgSourcePriorityFlow = MutableStateFlow(DynamicBgSourcePriority.DYNAMIC_COVER_THEN_MV)
    val dynamicBgSourcePriorityFlow: StateFlow<DynamicBgSourcePriority> = _dynamicBgSourcePriorityFlow.asStateFlow()

    private val _dynamicBgAllowCellularFlow = MutableStateFlow(true)
    val dynamicBgAllowCellularFlow: StateFlow<Boolean> = _dynamicBgAllowCellularFlow.asStateFlow()

    private val _floatingLyricEnabledFlow = MutableStateFlow(false)
    val floatingLyricEnabledFlow: StateFlow<Boolean> = _floatingLyricEnabledFlow.asStateFlow()

    private val _floatingLyricLockedFlow = MutableStateFlow(false)
    val floatingLyricLockedFlow: StateFlow<Boolean> = _floatingLyricLockedFlow.asStateFlow()

    private val _floatingLyricExpandedFlow = MutableStateFlow(false)
    val floatingLyricExpandedFlow: StateFlow<Boolean> = _floatingLyricExpandedFlow.asStateFlow()

    private val _floatingLyricFontSizeSpFlow = MutableStateFlow(18f)
    val floatingLyricFontSizeSpFlow: StateFlow<Float> = _floatingLyricFontSizeSpFlow.asStateFlow()

    private val _floatingLyricFontWeightFlow = MutableStateFlow(700)
    val floatingLyricFontWeightFlow: StateFlow<Int> = _floatingLyricFontWeightFlow.asStateFlow()

    private val _floatingLyricStrokeEnabledFlow = MutableStateFlow(true)
    val floatingLyricStrokeEnabledFlow: StateFlow<Boolean> = _floatingLyricStrokeEnabledFlow.asStateFlow()

    private val _floatingLyricStrokeWidthDpFlow = MutableStateFlow(2.2f)
    val floatingLyricStrokeWidthDpFlow: StateFlow<Float> = _floatingLyricStrokeWidthDpFlow.asStateFlow()

    private val _floatingLyricBgAlphaFlow = MutableStateFlow(0.0f)
    val floatingLyricBgAlphaFlow: StateFlow<Float> = _floatingLyricBgAlphaFlow.asStateFlow()

    private val _floatingLyricTextAlignmentFlow = MutableStateFlow(FloatingLyricAlignment.CENTER)
    val floatingLyricTextAlignmentFlow: StateFlow<FloatingLyricAlignment> = _floatingLyricTextAlignmentFlow.asStateFlow()

    private val _floatingLyricShowTranslationFlow = MutableStateFlow(true)
    val floatingLyricShowTranslationFlow: StateFlow<Boolean> = _floatingLyricShowTranslationFlow.asStateFlow()

    private val _floatingLyricShowRomajiFlow = MutableStateFlow(true)
    val floatingLyricShowRomajiFlow: StateFlow<Boolean> = _floatingLyricShowRomajiFlow.asStateFlow()

    private val _floatingLyricFollowCoverColorFlow = MutableStateFlow(true)
    val floatingLyricFollowCoverColorFlow: StateFlow<Boolean> = _floatingLyricFollowCoverColorFlow.asStateFlow()

    private val _floatingLyricCustomActiveColorFlow = MutableStateFlow(0xFFCFBCFFL)
    val floatingLyricCustomActiveColorFlow: StateFlow<Long> = _floatingLyricCustomActiveColorFlow.asStateFlow()

    private val _floatingLyricCustomInactiveColorFlow = MutableStateFlow(0xFFFFFFFFL)
    val floatingLyricCustomInactiveColorFlow: StateFlow<Long> = _floatingLyricCustomInactiveColorFlow.asStateFlow()

    private val _floatingLyricCustomStrokeColorFlow = MutableStateFlow(0xCC121218L)
    val floatingLyricCustomStrokeColorFlow: StateFlow<Long> = _floatingLyricCustomStrokeColorFlow.asStateFlow()

    private val _floatingLyricPortraitYFractionFlow = MutableStateFlow(0.12f)
    val floatingLyricPortraitYFractionFlow: StateFlow<Float> = _floatingLyricPortraitYFractionFlow.asStateFlow()

    private val _floatingLyricLandscapeYFractionFlow = MutableStateFlow(0.08f)
    val floatingLyricLandscapeYFractionFlow: StateFlow<Float> = _floatingLyricLandscapeYFractionFlow.asStateFlow()

    private val _floatingLyricCompactWidthDpFlow = MutableStateFlow(310f)
    val floatingLyricCompactWidthDpFlow: StateFlow<Float> = _floatingLyricCompactWidthDpFlow.asStateFlow()

    private val _floatingLyricCompactHeightDpFlow = MutableStateFlow(96f)
    val floatingLyricCompactHeightDpFlow: StateFlow<Float> = _floatingLyricCompactHeightDpFlow.asStateFlow()

    private val _floatingLyricExpandedHeightDpFlow = MutableStateFlow(320f)
    val floatingLyricExpandedHeightDpFlow: StateFlow<Float> = _floatingLyricExpandedHeightDpFlow.asStateFlow()

    private val _floatingLyricAutoHideOnPauseFlow = MutableStateFlow(true)
    val floatingLyricAutoHideOnPauseFlow: StateFlow<Boolean> = _floatingLyricAutoHideOnPauseFlow.asStateFlow()

    private val _floatingLyricAutoHideInPlayerScreenFlow = MutableStateFlow(true)
    val floatingLyricAutoHideInPlayerScreenFlow: StateFlow<Boolean> = _floatingLyricAutoHideInPlayerScreenFlow.asStateFlow()

    fun init(context: Context) {
        prefs = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
        _themeFlow.value = themeMode
        _monetFlow.value = useMonetColors
        _colorVariantFlow.value = colorVariant
        _contrastLevelFlow.value = contrastLevel
        _useMaterialBgFlow.value = useMaterialBackground
        _glasmioEnabledFlow.value = glasmioEnabled
        _playerBlurCoverBgFlow.value = playerBlurCoverBackground
        _accentColorFlow.value = customAccentColor
        _lightBgColorFlow.value = customLightBgColor
        _darkBgColorFlow.value = customDarkBgColor
        _accentHFlow.value = customAccentH
        _accentSFlow.value = customAccentS
        _accentLFlow.value = customAccentL
        _bgHFlow.value = customBgH
        _bgSFlow.value = customBgS
        _bgLFlow.value = customBgL
        _gridColumnsFlow.value = gridColumns
        _showMatchStatusFlow.value = showMatchStatus
        _liveIslandEnabledFlow.value = liveIslandEnabled
        _volumeNormalizationFlow.value = volumeNormalizationEnabled
        _targetLoudnessFlow.value = targetLoudnessLufs
        _loudnessPeakLimitFlow.value = loudnessPeakLimitEnabled
        _loudnessNegativeGainOnlyFlow.value = loudnessNegativeGainOnly
        _loudnessOffsetModeFlow.value = loudnessOffsetMode
        _loudnessOffsetPercentFlow.value = loudnessOffsetPercent
        _loudnessOffsetTenthsDbFlow.value = loudnessOffsetTenthsDb
        _loudnessPrefetchCountFlow.value = loudnessPrefetchCount
        _usbExclusiveModeFlow.value = usbExclusiveMode
        _keepPlayingOnTaskRemovedFlow.value = keepPlayingOnTaskRemoved
        _usbPreAttenuationEnabledFlow.value = usbPreAttenuationEnabled
        _usbAttenuationMatchModeFlow.value = usbAttenuationMatchMode
        _usbDefaultAttenuationDbFlow.value = usbDefaultAttenuationDb
        _usbDeviceAttenuationMapFlow.value = usbDeviceAttenuationMap
        _playbackFadeEnabledFlow.value = playbackFadeEnabled
        _playbackFadeDurationMsFlow.value = playbackFadeDurationMs
        _updateChannelFlow.value = updateChannel
        _autoCheckUpdateFlow.value = autoCheckUpdate
        _shuffleQueueUseOriginalOrderFlow.value = shuffleQueueUseOriginalOrder
        _lyricShowTranslationFlow.value = lyricShowTranslation
        _lyricShowRomajiFlow.value = lyricShowRomaji
        _neteaseScrobbleEnabledFlow.value = neteaseScrobbleEnabled
        _playerBackgroundModeFlow.value = playerBackgroundMode
        _playerBlurCoverBgFlow.value = playerBlurCoverBackground
        _dynamicBgFillModeFlow.value = dynamicBgFillMode
        _dynamicBgSourcePriorityFlow.value = dynamicBgSourcePriority
        _dynamicBgAllowCellularFlow.value = dynamicBgAllowCellular
        _floatingLyricEnabledFlow.value = floatingLyricEnabled
        _floatingLyricLockedFlow.value = floatingLyricLocked
        _floatingLyricExpandedFlow.value = floatingLyricExpanded
        _floatingLyricFontSizeSpFlow.value = floatingLyricFontSizeSp
        _floatingLyricFontWeightFlow.value = floatingLyricFontWeight
        _floatingLyricStrokeEnabledFlow.value = floatingLyricStrokeEnabled
        _floatingLyricStrokeWidthDpFlow.value = floatingLyricStrokeWidthDp
        _floatingLyricBgAlphaFlow.value = floatingLyricBgAlpha
        _floatingLyricTextAlignmentFlow.value = floatingLyricTextAlignment
        _floatingLyricShowTranslationFlow.value = floatingLyricShowTranslation
        _floatingLyricShowRomajiFlow.value = floatingLyricShowRomaji
        _floatingLyricFollowCoverColorFlow.value = floatingLyricFollowCoverColor
        _floatingLyricCustomActiveColorFlow.value = floatingLyricCustomActiveColor
        _floatingLyricCustomInactiveColorFlow.value = floatingLyricCustomInactiveColor
        _floatingLyricCustomStrokeColorFlow.value = floatingLyricCustomStrokeColor
        _floatingLyricPortraitYFractionFlow.value = floatingLyricPortraitYFraction
        _floatingLyricLandscapeYFractionFlow.value = floatingLyricLandscapeYFraction
        _floatingLyricCompactWidthDpFlow.value = floatingLyricCompactWidthDp
        _floatingLyricCompactHeightDpFlow.value = floatingLyricCompactHeightDp
        _floatingLyricExpandedHeightDpFlow.value = floatingLyricExpandedHeightDp
        _floatingLyricAutoHideOnPauseFlow.value = floatingLyricAutoHideOnPause
        _floatingLyricAutoHideInPlayerScreenFlow.value = floatingLyricAutoHideInPlayerScreen
    }

    var themeMode: String
        get() = if (::prefs.isInitialized) prefs.getString(KEY_THEME_MODE, THEME_SYSTEM) ?: THEME_SYSTEM else _themeFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putString(KEY_THEME_MODE, value).apply()
            }
            _themeFlow.value = value
        }

    var useMonetColors: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_USE_MONET_COLORS, Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) else _monetFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_USE_MONET_COLORS, value).apply()
            }
            _monetFlow.value = value
        }

    var colorVariant: ColorVariant
        get() = if (::prefs.isInitialized) {
            ColorVariant.fromKey(prefs.getString(KEY_COLOR_VARIANT, ColorVariant.EXPRESSIVE.key) ?: ColorVariant.EXPRESSIVE.key)
        } else _colorVariantFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putString(KEY_COLOR_VARIANT, value.key).apply()
            }
            _colorVariantFlow.value = value
        }

    var contrastLevel: ContrastLevel
        get() = if (::prefs.isInitialized) {
            ContrastLevel.fromKey(prefs.getString(KEY_CONTRAST_LEVEL, ContrastLevel.STANDARD.key) ?: ContrastLevel.STANDARD.key)
        } else _contrastLevelFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putString(KEY_CONTRAST_LEVEL, value.key).apply()
            }
            _contrastLevelFlow.value = value
        }

    var useMaterialBackground: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_USE_MATERIAL_BG, true) else _useMaterialBgFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_USE_MATERIAL_BG, value).apply()
            }
            _useMaterialBgFlow.value = value
        }

    var glasmioEnabled: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_GLASMIO_ENABLED, false) else _glasmioEnabledFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_GLASMIO_ENABLED, value).apply()
            }
            _glasmioEnabledFlow.value = value
        }

    var playerBackgroundMode: PlayerBackgroundMode
        get() = if (::prefs.isInitialized) {
            if (prefs.contains(KEY_PLAYER_BACKGROUND_MODE)) {
                PlayerBackgroundMode.fromKey(prefs.getString(KEY_PLAYER_BACKGROUND_MODE, PlayerBackgroundMode.BLUR_COVER.key))
            } else {
                val legacyBlur = prefs.getBoolean(KEY_PLAYER_BLUR_COVER_BG, true)
                if (legacyBlur) PlayerBackgroundMode.BLUR_COVER else PlayerBackgroundMode.SOLID_THEME
            }
        } else {
            _playerBackgroundModeFlow.value
        }
        set(value) {
            val blurEffective = value != PlayerBackgroundMode.SOLID_THEME
            if (::prefs.isInitialized) {
                prefs.edit()
                    .putString(KEY_PLAYER_BACKGROUND_MODE, value.key)
                    .putBoolean(KEY_PLAYER_BLUR_COVER_BG, blurEffective)
                    .apply()
            }
            _playerBackgroundModeFlow.value = value
            _playerBlurCoverBgFlow.value = blurEffective
        }

    var playerBlurCoverBackground: Boolean
        get() = if (::prefs.isInitialized) {
            if (prefs.contains(KEY_PLAYER_BACKGROUND_MODE)) {
                playerBackgroundMode != PlayerBackgroundMode.SOLID_THEME
            } else {
                prefs.getBoolean(KEY_PLAYER_BLUR_COVER_BG, true)
            }
        } else {
            _playerBlurCoverBgFlow.value
        }
        set(value) {
            val mappedMode = if (value) PlayerBackgroundMode.BLUR_COVER else PlayerBackgroundMode.SOLID_THEME
            if (::prefs.isInitialized) {
                prefs.edit()
                    .putBoolean(KEY_PLAYER_BLUR_COVER_BG, value)
                    .putString(KEY_PLAYER_BACKGROUND_MODE, mappedMode.key)
                    .apply()
            }
            _playerBlurCoverBgFlow.value = value
            _playerBackgroundModeFlow.value = mappedMode
        }

    var customAccentColor: Long
        get() = if (::prefs.isInitialized) prefs.getLong(KEY_CUSTOM_ACCENT_COLOR, DEFAULT_ACCENT_COLOR) else _accentColorFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putLong(KEY_CUSTOM_ACCENT_COLOR, value).apply()
            }
            _accentColorFlow.value = value
        }

    var customLightBgColor: Long
        get() = if (::prefs.isInitialized) prefs.getLong(KEY_CUSTOM_LIGHT_BG_COLOR, DEFAULT_LIGHT_BG_COLOR) else _lightBgColorFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putLong(KEY_CUSTOM_LIGHT_BG_COLOR, value).apply()
            }
            _lightBgColorFlow.value = value
        }

    var customDarkBgColor: Long
        get() = if (::prefs.isInitialized) prefs.getLong(KEY_CUSTOM_DARK_BG_COLOR, DEFAULT_DARK_BG_COLOR) else _darkBgColorFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putLong(KEY_CUSTOM_DARK_BG_COLOR, value).apply()
            }
            _darkBgColorFlow.value = value
        }

    var customAccentH: Float
        get() = if (::prefs.isInitialized) prefs.getFloat(KEY_CUSTOM_ACCENT_H, 256f) else _accentHFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putFloat(KEY_CUSTOM_ACCENT_H, value).apply()
            }
            _accentHFlow.value = value
        }

    var customAccentS: Float
        get() = if (::prefs.isInitialized) prefs.getFloat(KEY_CUSTOM_ACCENT_S, 34f) else _accentSFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putFloat(KEY_CUSTOM_ACCENT_S, value).apply()
            }
            _accentSFlow.value = value
        }

    var customAccentL: Float
        get() = if (::prefs.isInitialized) prefs.getFloat(KEY_CUSTOM_ACCENT_L, 48f) else _accentLFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putFloat(KEY_CUSTOM_ACCENT_L, value).apply()
            }
            _accentLFlow.value = value
        }

    var customBgH: Float
        get() = if (::prefs.isInitialized) prefs.getFloat(KEY_CUSTOM_BG_H, 0f) else _bgHFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putFloat(KEY_CUSTOM_BG_H, value).apply()
            }
            _bgHFlow.value = value
        }

    var customBgS: Float
        get() = if (::prefs.isInitialized) prefs.getFloat(KEY_CUSTOM_BG_S, 0f) else _bgSFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putFloat(KEY_CUSTOM_BG_S, value).apply()
            }
            _bgSFlow.value = value
        }

    var customBgL: Float
        get() = if (::prefs.isInitialized) prefs.getFloat(KEY_CUSTOM_BG_L, 98f) else _bgLFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putFloat(KEY_CUSTOM_BG_L, value).apply()
            }
            _bgLFlow.value = value
        }

    var gridColumns: Int
        get() = if (::prefs.isInitialized) prefs.getInt(KEY_GRID_COLUMNS, 2) else _gridColumnsFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putInt(KEY_GRID_COLUMNS, value).apply()
            }
            _gridColumnsFlow.value = value
        }

    var showMatchStatus: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_SHOW_MATCH_STATUS, false) else _showMatchStatusFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_SHOW_MATCH_STATUS, value).apply()
            }
            _showMatchStatusFlow.value = value
        }

    var liveIslandEnabled: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_LIVE_ISLAND_ENABLED, false) else _liveIslandEnabledFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_LIVE_ISLAND_ENABLED, value).apply()
            }
            _liveIslandEnabledFlow.value = value
        }

    var playbackRepeatMode: String
        get() = if (::prefs.isInitialized) prefs.getString(KEY_PLAYBACK_REPEAT_MODE, "OFF") ?: "OFF" else "OFF"
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putString(KEY_PLAYBACK_REPEAT_MODE, value).apply()
            }
        }

    var playbackShuffleEnabled: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_PLAYBACK_SHUFFLE_ENABLED, false) else false
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_PLAYBACK_SHUFFLE_ENABLED, value).apply()
            }
        }

    var shuffleQueueUseOriginalOrder: Boolean
        get() = if (::prefs.isInitialized) {
            when {
                prefs.contains(KEY_SHUFFLE_QUEUE_USE_ORIGINAL_ORDER) ->
                    prefs.getBoolean(KEY_SHUFFLE_QUEUE_USE_ORIGINAL_ORDER, false)
                prefs.contains(KEY_SHUFFLE_QUEUE_SHOW_ACTUAL_ORDER) ->
                    !prefs.getBoolean(KEY_SHUFFLE_QUEUE_SHOW_ACTUAL_ORDER, true)
                else -> false
            }
        } else {
            _shuffleQueueUseOriginalOrderFlow.value
        }
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit()
                    .putBoolean(KEY_SHUFFLE_QUEUE_USE_ORIGINAL_ORDER, value)
                    .putBoolean(KEY_SHUFFLE_QUEUE_SHOW_ACTUAL_ORDER, !value)
                    .apply()
            }
            _shuffleQueueUseOriginalOrderFlow.value = value
        }

    var volumeNormalizationEnabled: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_VOLUME_NORMALIZATION_ENABLED, true) else _volumeNormalizationFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_VOLUME_NORMALIZATION_ENABLED, value).apply()
            }
            _volumeNormalizationFlow.value = value
        }

    var targetLoudnessLufs: Float
        get() = if (::prefs.isInitialized) prefs.getFloat(KEY_TARGET_LOUDNESS_LUFS, -14.0f) else _targetLoudnessFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putFloat(KEY_TARGET_LOUDNESS_LUFS, value).apply()
            }
            _targetLoudnessFlow.value = value
        }

    var loudnessPeakLimitEnabled: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_LOUDNESS_PEAK_LIMIT_ENABLED, true) else _loudnessPeakLimitFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_LOUDNESS_PEAK_LIMIT_ENABLED, value).apply()
            }
            _loudnessPeakLimitFlow.value = value
        }

    var loudnessNegativeGainOnly: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_LOUDNESS_NEGATIVE_GAIN_ONLY, false) else _loudnessNegativeGainOnlyFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_LOUDNESS_NEGATIVE_GAIN_ONLY, value).apply()
            }
            _loudnessNegativeGainOnlyFlow.value = value
        }

    var loudnessOffsetMode: LoudnessOffsetMode
        get() = if (::prefs.isInitialized) {
            LoudnessOffsetMode.fromKey(prefs.getString(KEY_LOUDNESS_OFFSET_MODE, LoudnessOffsetMode.VOLUME_PERCENT.key))
        } else {
            _loudnessOffsetModeFlow.value
        }
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putString(KEY_LOUDNESS_OFFSET_MODE, value.key).apply()
            }
            _loudnessOffsetModeFlow.value = value
        }

    var loudnessOffsetPercent: Int
        get() = (if (::prefs.isInitialized) {
            prefs.getInt(KEY_LOUDNESS_OFFSET_PERCENT, LOUDNESS_OFFSET_PERCENT_DEFAULT)
        } else {
            _loudnessOffsetPercentFlow.value
        }).coerceIn(LOUDNESS_OFFSET_PERCENT_MIN, LOUDNESS_OFFSET_PERCENT_MAX)
        set(value) {
            val clamped = value.coerceIn(LOUDNESS_OFFSET_PERCENT_MIN, LOUDNESS_OFFSET_PERCENT_MAX)
            if (::prefs.isInitialized) {
                prefs.edit().putInt(KEY_LOUDNESS_OFFSET_PERCENT, clamped).apply()
            }
            _loudnessOffsetPercentFlow.value = clamped
        }

    /** 以 0.1 dB 为单位的整数存储（-25..25 对应 -2.5 dB..+2.5 dB），避免浮点累加误差 */
    var loudnessOffsetTenthsDb: Int
        get() = (if (::prefs.isInitialized) {
            prefs.getInt(KEY_LOUDNESS_OFFSET_TENTHS_DB, LOUDNESS_OFFSET_TENTHS_DB_DEFAULT)
        } else {
            _loudnessOffsetTenthsDbFlow.value
        }).coerceIn(LOUDNESS_OFFSET_TENTHS_DB_MIN, LOUDNESS_OFFSET_TENTHS_DB_MAX)
        set(value) {
            val clamped = value.coerceIn(LOUDNESS_OFFSET_TENTHS_DB_MIN, LOUDNESS_OFFSET_TENTHS_DB_MAX)
            if (::prefs.isInitialized) {
                prefs.edit().putInt(KEY_LOUDNESS_OFFSET_TENTHS_DB, clamped).apply()
            }
            _loudnessOffsetTenthsDbFlow.value = clamped
        }

    fun computeLoudnessOffsetDb(
        mode: LoudnessOffsetMode = loudnessOffsetMode,
        percent: Int = loudnessOffsetPercent,
        tenthsDb: Int = loudnessOffsetTenthsDb
    ): Float {
        return when (mode) {
            LoudnessOffsetMode.VOLUME_PERCENT -> {
                val safePct = percent.coerceIn(LOUDNESS_OFFSET_PERCENT_MIN, LOUDNESS_OFFSET_PERCENT_MAX)
                if (safePct == LOUDNESS_OFFSET_PERCENT_DEFAULT) 0.0f
                else (20.0 * log10(safePct / 100.0)).toFloat()
            }
            LoudnessOffsetMode.TARGET_DB -> {
                tenthsDb.coerceIn(LOUDNESS_OFFSET_TENTHS_DB_MIN, LOUDNESS_OFFSET_TENTHS_DB_MAX) / 10.0f
            }
        }
    }

    val effectiveTargetLoudnessLufs: Float
        get() = targetLoudnessLufs + computeLoudnessOffsetDb()

    /** 音量均衡队列预加载曲目数量（0 表示禁用，最大 20 首，默认 3 首） */
    var loudnessPrefetchCount: Int
        get() = (if (::prefs.isInitialized) {
            prefs.getInt(KEY_LOUDNESS_PREFETCH_COUNT, LOUDNESS_PREFETCH_COUNT_DEFAULT)
        } else {
            _loudnessPrefetchCountFlow.value
        }).coerceIn(LOUDNESS_PREFETCH_COUNT_MIN, LOUDNESS_PREFETCH_COUNT_MAX)
        set(value) {
            val clamped = value.coerceIn(LOUDNESS_PREFETCH_COUNT_MIN, LOUDNESS_PREFETCH_COUNT_MAX)
            if (::prefs.isInitialized) {
                prefs.edit().putInt(KEY_LOUDNESS_PREFETCH_COUNT, clamped).apply()
            }
            _loudnessPrefetchCountFlow.value = clamped
        }

    var usbExclusiveMode: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_USB_EXCLUSIVE_MODE, false) else _usbExclusiveModeFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_USB_EXCLUSIVE_MODE, value).apply()
            }
            _usbExclusiveModeFlow.value = value
        }

    var keepPlayingOnTaskRemoved: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_KEEP_PLAYING_ON_TASK_REMOVED, true) else _keepPlayingOnTaskRemovedFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_KEEP_PLAYING_ON_TASK_REMOVED, value).apply()
            }
            _keepPlayingOnTaskRemovedFlow.value = value
        }

    var usbPreAttenuationEnabled: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_USB_PRE_ATTENUATION_ENABLED, false) else _usbPreAttenuationEnabledFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_USB_PRE_ATTENUATION_ENABLED, value).apply()
            }
            _usbPreAttenuationEnabledFlow.value = value
        }

    var usbAttenuationMatchMode: UsbAttenuationMatchMode
        get() = if (::prefs.isInitialized) {
            UsbAttenuationMatchMode.fromKey(
                prefs.getString(KEY_USB_ATTENUATION_MATCH_MODE, UsbAttenuationMatchMode.BY_UID.key)
            )
        } else {
            _usbAttenuationMatchModeFlow.value
        }
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putString(KEY_USB_ATTENUATION_MATCH_MODE, value.key).apply()
            }
            _usbAttenuationMatchModeFlow.value = value
        }

    var usbDefaultAttenuationDb: Float
        get() = (if (::prefs.isInitialized) {
            prefs.getFloat(KEY_USB_DEFAULT_ATTENUATION_DB, USB_ATTENUATION_DB_DEFAULT)
        } else {
            _usbDefaultAttenuationDbFlow.value
        }).coerceIn(USB_ATTENUATION_DB_MIN, USB_ATTENUATION_DB_MAX)
        set(value) {
            val clamped = value.coerceIn(USB_ATTENUATION_DB_MIN, USB_ATTENUATION_DB_MAX)
            if (::prefs.isInitialized) {
                prefs.edit().putFloat(KEY_USB_DEFAULT_ATTENUATION_DB, clamped).apply()
            }
            _usbDefaultAttenuationDbFlow.value = clamped
        }

    var usbDeviceAttenuationMap: Map<String, Float>
        get() {
            if (!::prefs.isInitialized) return _usbDeviceAttenuationMapFlow.value
            val raw = prefs.getString(KEY_USB_DEVICE_ATTENUATION_MAP_JSON, null) ?: return emptyMap()
            return runCatching {
                val obj = JSONObject(raw)
                buildMap {
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val value = obj.optDouble(key, USB_ATTENUATION_DB_DEFAULT.toDouble()).toFloat()
                            .coerceIn(USB_ATTENUATION_DB_MIN, USB_ATTENUATION_DB_MAX)
                        put(key, value)
                    }
                }
            }.getOrDefault(emptyMap())
        }
        set(value) {
            val sanitized = value.mapValues { (_, db) ->
                db.coerceIn(USB_ATTENUATION_DB_MIN, USB_ATTENUATION_DB_MAX)
            }
            if (::prefs.isInitialized) {
                val obj = JSONObject()
                sanitized.forEach { (k, v) -> obj.put(k, v.toDouble()) }
                prefs.edit().putString(KEY_USB_DEVICE_ATTENUATION_MAP_JSON, obj.toString()).apply()
            }
            _usbDeviceAttenuationMapFlow.value = sanitized
        }

    fun buildUsbUidKey(vendorId: Int, productId: Int): String? {
        if (vendorId == 0 && productId == 0) return null
        return "uid:%04X:%04X".format(vendorId, productId)
    }

    fun buildUsbNameKey(name: String?): String? {
        val normalized = name?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return "name:$normalized"
    }

    fun activeUsbDeviceKey(details: UsbDeviceDetails?, deviceName: String?): String? {
        val uidKey = details?.let { buildUsbUidKey(it.vendorId, it.productId) }
        val nameKey = buildUsbNameKey(details?.productName ?: deviceName)
        return when (usbAttenuationMatchMode) {
            UsbAttenuationMatchMode.GLOBAL -> null
            UsbAttenuationMatchMode.BY_UID -> uidKey ?: nameKey
            UsbAttenuationMatchMode.BY_NAME -> nameKey ?: uidKey
        }
    }

    fun setUsbDeviceAttenuationDb(deviceKey: String, db: Float) {
        val updated = usbDeviceAttenuationMap.toMutableMap()
        updated[deviceKey] = db.coerceIn(USB_ATTENUATION_DB_MIN, USB_ATTENUATION_DB_MAX)
        usbDeviceAttenuationMap = updated
    }

    fun removeUsbDeviceAttenuation(deviceKey: String) {
        val updated = usbDeviceAttenuationMap.toMutableMap()
        if (updated.remove(deviceKey) != null) {
            usbDeviceAttenuationMap = updated
        }
    }

    fun resolveUsbPreAttenuationDb(details: UsbDeviceDetails?, deviceName: String?): Float {
        if (!usbPreAttenuationEnabled) return 0.0f
        if (details == null && deviceName.isNullOrBlank()) return 0.0f
        val map = usbDeviceAttenuationMap
        val uidKey = details?.let { buildUsbUidKey(it.vendorId, it.productId) }
        val nameKey = buildUsbNameKey(details?.productName ?: deviceName)
        return when (usbAttenuationMatchMode) {
            UsbAttenuationMatchMode.GLOBAL -> usbDefaultAttenuationDb
            UsbAttenuationMatchMode.BY_UID ->
                uidKey?.let { map[it] } ?: nameKey?.let { map[it] } ?: usbDefaultAttenuationDb
            UsbAttenuationMatchMode.BY_NAME ->
                nameKey?.let { map[it] } ?: uidKey?.let { map[it] } ?: usbDefaultAttenuationDb
        }.coerceIn(USB_ATTENUATION_DB_MIN, USB_ATTENUATION_DB_MAX)
    }

    var playbackFadeEnabled: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_PLAYBACK_FADE_ENABLED, true) else _playbackFadeEnabledFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_PLAYBACK_FADE_ENABLED, value).apply()
            }
            _playbackFadeEnabledFlow.value = value
        }

    var playbackFadeDurationMs: Int
        get() = if (::prefs.isInitialized) prefs.getInt(KEY_PLAYBACK_FADE_DURATION_MS, 750) else _playbackFadeDurationMsFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putInt(KEY_PLAYBACK_FADE_DURATION_MS, value).apply()
            }
            _playbackFadeDurationMsFlow.value = value
        }

    var updateChannel: UpdateChannel
        get() = if (::prefs.isInitialized) {
            UpdateChannel.fromKey(prefs.getString(KEY_UPDATE_CHANNEL, UpdateChannel.RELEASE.key) ?: UpdateChannel.RELEASE.key)
        } else _updateChannelFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putString(KEY_UPDATE_CHANNEL, value.key).apply()
            }
            _updateChannelFlow.value = value
        }

    var autoCheckUpdate: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_AUTO_CHECK_UPDATE, true) else _autoCheckUpdateFlow.value
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_AUTO_CHECK_UPDATE, value).apply()
            }
            _autoCheckUpdateFlow.value = value
        }

    var lastPlaybackPlaylistJson: String
        get() = if (::prefs.isInitialized) prefs.getString(KEY_LAST_PLAYBACK_PLAYLIST_JSON, "") ?: "" else ""
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putString(KEY_LAST_PLAYBACK_PLAYLIST_JSON, value).apply()
            }
        }

    var lastPlaybackIndex: Int
        get() = if (::prefs.isInitialized) prefs.getInt(KEY_LAST_PLAYBACK_INDEX, 0) else 0
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putInt(KEY_LAST_PLAYBACK_INDEX, value).apply()
            }
        }

    var lastPlaybackSourceType: String
        get() = if (::prefs.isInitialized) prefs.getString(KEY_LAST_PLAYBACK_SOURCE_TYPE, "NONE") ?: "NONE" else "NONE"
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putString(KEY_LAST_PLAYBACK_SOURCE_TYPE, value).apply()
            }
        }

    var lyricShowTranslation: Boolean
        get() = if (::prefs.isInitialized) {
            prefs.getBoolean(KEY_LYRIC_SHOW_TRANSLATION, DEFAULT_LYRIC_SHOW_TRANSLATION)
        } else {
            _lyricShowTranslationFlow.value
        }
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_LYRIC_SHOW_TRANSLATION, value).apply()
            }
            _lyricShowTranslationFlow.value = value
        }

    var lyricShowRomaji: Boolean
        get() = if (::prefs.isInitialized) {
            prefs.getBoolean(KEY_LYRIC_SHOW_ROMAJI, DEFAULT_LYRIC_SHOW_ROMAJI)
        } else {
            _lyricShowRomajiFlow.value
        }
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_LYRIC_SHOW_ROMAJI, value).apply()
            }
            _lyricShowRomajiFlow.value = value
        }

    var neteaseScrobbleEnabled: Boolean
        get() = if (::prefs.isInitialized) {
            prefs.getBoolean(KEY_NETEASE_SCROBBLE_ENABLED, false)
        } else {
            _neteaseScrobbleEnabledFlow.value
        }
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit().putBoolean(KEY_NETEASE_SCROBBLE_ENABLED, value).apply()
            }
            _neteaseScrobbleEnabledFlow.value = value
        }

    var dynamicBgFillMode: DynamicBgFillMode
        get() = if (::prefs.isInitialized) {
            DynamicBgFillMode.fromKey(prefs.getString(KEY_DYNAMIC_BG_FILL_MODE, DynamicBgFillMode.CROP_FILL.key))
        } else _dynamicBgFillModeFlow.value
        set(value) {
            if (::prefs.isInitialized) prefs.edit().putString(KEY_DYNAMIC_BG_FILL_MODE, value.key).apply()
            _dynamicBgFillModeFlow.value = value
        }

    var dynamicBgSourcePriority: DynamicBgSourcePriority
        get() = if (::prefs.isInitialized) {
            DynamicBgSourcePriority.fromKey(prefs.getString(KEY_DYNAMIC_BG_SOURCE_PRIORITY, DynamicBgSourcePriority.DYNAMIC_COVER_THEN_MV.key))
        } else _dynamicBgSourcePriorityFlow.value
        set(value) {
            if (::prefs.isInitialized) prefs.edit().putString(KEY_DYNAMIC_BG_SOURCE_PRIORITY, value.key).apply()
            _dynamicBgSourcePriorityFlow.value = value
        }

    var dynamicBgAllowCellular: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_DYNAMIC_BG_ALLOW_CELLULAR, true) else _dynamicBgAllowCellularFlow.value
        set(value) {
            if (::prefs.isInitialized) prefs.edit().putBoolean(KEY_DYNAMIC_BG_ALLOW_CELLULAR, value).apply()
            _dynamicBgAllowCellularFlow.value = value
        }

    // ── 桌面歌词悬浮窗属性 ──

    var floatingLyricEnabled: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_FLOATING_LYRIC_ENABLED, false) else _floatingLyricEnabledFlow.value
        set(value) {
            if (::prefs.isInitialized) prefs.edit().putBoolean(KEY_FLOATING_LYRIC_ENABLED, value).apply()
            _floatingLyricEnabledFlow.value = value
        }

    var floatingLyricLocked: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_FLOATING_LYRIC_LOCKED, false) else _floatingLyricLockedFlow.value
        set(value) {
            if (::prefs.isInitialized) prefs.edit().putBoolean(KEY_FLOATING_LYRIC_LOCKED, value).apply()
            _floatingLyricLockedFlow.value = value
        }

    var floatingLyricExpanded: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_FLOATING_LYRIC_EXPANDED, false) else _floatingLyricExpandedFlow.value
        set(value) {
            if (::prefs.isInitialized) prefs.edit().putBoolean(KEY_FLOATING_LYRIC_EXPANDED, value).apply()
            _floatingLyricExpandedFlow.value = value
        }

    var floatingLyricFontSizeSp: Float
        get() = (if (::prefs.isInitialized) prefs.getFloat(KEY_FLOATING_LYRIC_FONT_SIZE_SP, 18f) else _floatingLyricFontSizeSpFlow.value).coerceIn(12f, 32f)
        set(value) {
            val clamped = value.coerceIn(12f, 32f)
            if (::prefs.isInitialized) prefs.edit().putFloat(KEY_FLOATING_LYRIC_FONT_SIZE_SP, clamped).apply()
            _floatingLyricFontSizeSpFlow.value = clamped
        }

    var floatingLyricFontWeight: Int
        get() = (if (::prefs.isInitialized) prefs.getInt(KEY_FLOATING_LYRIC_FONT_WEIGHT, 700) else _floatingLyricFontWeightFlow.value).coerceIn(400, 900)
        set(value) {
            val clamped = value.coerceIn(400, 900)
            if (::prefs.isInitialized) prefs.edit().putInt(KEY_FLOATING_LYRIC_FONT_WEIGHT, clamped).apply()
            _floatingLyricFontWeightFlow.value = clamped
        }

    var floatingLyricStrokeEnabled: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_FLOATING_LYRIC_STROKE_ENABLED, true) else _floatingLyricStrokeEnabledFlow.value
        set(value) {
            if (::prefs.isInitialized) prefs.edit().putBoolean(KEY_FLOATING_LYRIC_STROKE_ENABLED, value).apply()
            _floatingLyricStrokeEnabledFlow.value = value
        }

    var floatingLyricStrokeWidthDp: Float
        get() = (if (::prefs.isInitialized) prefs.getFloat(KEY_FLOATING_LYRIC_STROKE_WIDTH_DP, 2.2f) else _floatingLyricStrokeWidthDpFlow.value).coerceIn(0.5f, 5f)
        set(value) {
            val clamped = value.coerceIn(0.5f, 5f)
            if (::prefs.isInitialized) prefs.edit().putFloat(KEY_FLOATING_LYRIC_STROKE_WIDTH_DP, clamped).apply()
            _floatingLyricStrokeWidthDpFlow.value = clamped
        }

    var floatingLyricBgAlpha: Float
        get() = (if (::prefs.isInitialized) prefs.getFloat(KEY_FLOATING_LYRIC_BG_ALPHA, 0.0f) else _floatingLyricBgAlphaFlow.value).coerceIn(0f, 0.9f)
        set(value) {
            val clamped = value.coerceIn(0f, 0.9f)
            if (::prefs.isInitialized) prefs.edit().putFloat(KEY_FLOATING_LYRIC_BG_ALPHA, clamped).apply()
            _floatingLyricBgAlphaFlow.value = clamped
        }

    var floatingLyricTextAlignment: FloatingLyricAlignment
        get() = if (::prefs.isInitialized) {
            FloatingLyricAlignment.fromKey(prefs.getString(KEY_FLOATING_LYRIC_TEXT_ALIGNMENT, FloatingLyricAlignment.CENTER.key))
        } else _floatingLyricTextAlignmentFlow.value
        set(value) {
            if (::prefs.isInitialized) prefs.edit().putString(KEY_FLOATING_LYRIC_TEXT_ALIGNMENT, value.key).apply()
            _floatingLyricTextAlignmentFlow.value = value
        }

    var floatingLyricShowTranslation: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_FLOATING_LYRIC_SHOW_TRANSLATION, true) else _floatingLyricShowTranslationFlow.value
        set(value) {
            if (::prefs.isInitialized) prefs.edit().putBoolean(KEY_FLOATING_LYRIC_SHOW_TRANSLATION, value).apply()
            _floatingLyricShowTranslationFlow.value = value
        }

    var floatingLyricShowRomaji: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_FLOATING_LYRIC_SHOW_ROMAJI, true) else _floatingLyricShowRomajiFlow.value
        set(value) {
            if (::prefs.isInitialized) prefs.edit().putBoolean(KEY_FLOATING_LYRIC_SHOW_ROMAJI, value).apply()
            _floatingLyricShowRomajiFlow.value = value
        }

    var floatingLyricFollowCoverColor: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_FLOATING_LYRIC_FOLLOW_COVER_COLOR, true) else _floatingLyricFollowCoverColorFlow.value
        set(value) {
            if (::prefs.isInitialized) prefs.edit().putBoolean(KEY_FLOATING_LYRIC_FOLLOW_COVER_COLOR, value).apply()
            _floatingLyricFollowCoverColorFlow.value = value
        }

    var floatingLyricCustomActiveColor: Long
        get() = if (::prefs.isInitialized) prefs.getLong(KEY_FLOATING_LYRIC_CUSTOM_ACTIVE_COLOR, 0xFFCFBCFFL) else _floatingLyricCustomActiveColorFlow.value
        set(value) {
            if (::prefs.isInitialized) prefs.edit().putLong(KEY_FLOATING_LYRIC_CUSTOM_ACTIVE_COLOR, value).apply()
            _floatingLyricCustomActiveColorFlow.value = value
        }

    var floatingLyricCustomInactiveColor: Long
        get() = if (::prefs.isInitialized) prefs.getLong(KEY_FLOATING_LYRIC_CUSTOM_INACTIVE_COLOR, 0xFFFFFFFFL) else _floatingLyricCustomInactiveColorFlow.value
        set(value) {
            if (::prefs.isInitialized) prefs.edit().putLong(KEY_FLOATING_LYRIC_CUSTOM_INACTIVE_COLOR, value).apply()
            _floatingLyricCustomInactiveColorFlow.value = value
        }

    var floatingLyricCustomStrokeColor: Long
        get() = if (::prefs.isInitialized) prefs.getLong(KEY_FLOATING_LYRIC_CUSTOM_STROKE_COLOR, 0xCC121218L) else _floatingLyricCustomStrokeColorFlow.value
        set(value) {
            if (::prefs.isInitialized) prefs.edit().putLong(KEY_FLOATING_LYRIC_CUSTOM_STROKE_COLOR, value).apply()
            _floatingLyricCustomStrokeColorFlow.value = value
        }

    var floatingLyricPortraitYFraction: Float
        get() = (if (::prefs.isInitialized) prefs.getFloat(KEY_FLOATING_LYRIC_PORTRAIT_Y_FRACTION, 0.12f) else _floatingLyricPortraitYFractionFlow.value).coerceIn(0.02f, 0.85f)
        set(value) {
            val clamped = value.coerceIn(0.02f, 0.85f)
            if (::prefs.isInitialized) prefs.edit().putFloat(KEY_FLOATING_LYRIC_PORTRAIT_Y_FRACTION, clamped).apply()
            _floatingLyricPortraitYFractionFlow.value = clamped
        }

    var floatingLyricLandscapeYFraction: Float
        get() = (if (::prefs.isInitialized) prefs.getFloat(KEY_FLOATING_LYRIC_LANDSCAPE_Y_FRACTION, 0.08f) else _floatingLyricLandscapeYFractionFlow.value).coerceIn(0.02f, 0.85f)
        set(value) {
            val clamped = value.coerceIn(0.02f, 0.85f)
            if (::prefs.isInitialized) prefs.edit().putFloat(KEY_FLOATING_LYRIC_LANDSCAPE_Y_FRACTION, clamped).apply()
            _floatingLyricLandscapeYFractionFlow.value = clamped
        }

    var floatingLyricCompactWidthDp: Float
        get() = (if (::prefs.isInitialized) prefs.getFloat(KEY_FLOATING_LYRIC_COMPACT_WIDTH_DP, 310f) else _floatingLyricCompactWidthDpFlow.value).coerceIn(200f, 440f)
        set(value) {
            val clamped = value.coerceIn(200f, 440f)
            if (::prefs.isInitialized) prefs.edit().putFloat(KEY_FLOATING_LYRIC_COMPACT_WIDTH_DP, clamped).apply()
            _floatingLyricCompactWidthDpFlow.value = clamped
        }

    var floatingLyricCompactHeightDp: Float
        get() = (if (::prefs.isInitialized) prefs.getFloat(KEY_FLOATING_LYRIC_COMPACT_HEIGHT_DP, 96f) else _floatingLyricCompactHeightDpFlow.value).coerceIn(44f, 180f)
        set(value) {
            val clamped = value.coerceIn(44f, 180f)
            if (::prefs.isInitialized) prefs.edit().putFloat(KEY_FLOATING_LYRIC_COMPACT_HEIGHT_DP, clamped).apply()
            _floatingLyricCompactHeightDpFlow.value = clamped
        }

    var floatingLyricExpandedHeightDp: Float
        get() = (if (::prefs.isInitialized) prefs.getFloat(KEY_FLOATING_LYRIC_EXPANDED_HEIGHT_DP, 320f) else _floatingLyricExpandedHeightDpFlow.value).coerceIn(220f, 520f)
        set(value) {
            val clamped = value.coerceIn(220f, 520f)
            if (::prefs.isInitialized) prefs.edit().putFloat(KEY_FLOATING_LYRIC_EXPANDED_HEIGHT_DP, clamped).apply()
            _floatingLyricExpandedHeightDpFlow.value = clamped
        }

    var floatingLyricAutoHideOnPause: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_FLOATING_LYRIC_AUTO_HIDE_ON_PAUSE, true) else _floatingLyricAutoHideOnPauseFlow.value
        set(value) {
            if (::prefs.isInitialized) prefs.edit().putBoolean(KEY_FLOATING_LYRIC_AUTO_HIDE_ON_PAUSE, value).apply()
            _floatingLyricAutoHideOnPauseFlow.value = value
        }

    var floatingLyricAutoHideInPlayerScreen: Boolean
        get() = if (::prefs.isInitialized) prefs.getBoolean(KEY_FLOATING_LYRIC_AUTO_HIDE_IN_PLAYER, true) else _floatingLyricAutoHideInPlayerScreenFlow.value
        set(value) {
            if (::prefs.isInitialized) prefs.edit().putBoolean(KEY_FLOATING_LYRIC_AUTO_HIDE_IN_PLAYER, value).apply()
            _floatingLyricAutoHideInPlayerScreenFlow.value = value
        }
}

enum class ColorVariant(
    val key: String,
    val label: String,
    val description: String
) {
    NEUTRAL("neutral", "Neutral", "克制、低彩度的界面基调"),
    TONAL_SPOT("tonal_spot", "Tonal Spot", "均衡的 Material 默认风格"),
    VIBRANT("vibrant", "Vibrant", "保留色相并显著提高彩度"),
    EXPRESSIVE("expressive", "Expressive", "旋转色相，产生更强个性"),
    MONOCHROME("monochrome", "Monochrome", "纯黑白，最大限度削弱色彩");

    companion object {
        fun fromKey(key: String): ColorVariant =
            entries.find { it.key.equals(key, ignoreCase = true) } ?: EXPRESSIVE
    }
}

enum class ContrastLevel(
    val key: String,
    val label: String,
    val shortLabel: String,
    val description: String,
    val levelValue: Float,
    val minTextContrast: Float,
    val minControlContrast: Float
) {
    STANDARD(
        key = "standard",
        label = "标准对比度 (0.0)",
        shortLabel = "标准",
        description = "平衡柔和的色阶过渡，符合 WCAG AA 阅读标准",
        levelValue = 0.0f,
        minTextContrast = 4.5f,
        minControlContrast = 3.0f
    ),
    MEDIUM(
        key = "medium",
        label = "中等对比度 (+0.5)",
        shortLabel = "中等",
        description = "增强按钮容器与背景的明暗反差，提升户外与歌词辨识度",
        levelValue = 0.5f,
        minTextContrast = 6.0f,
        minControlContrast = 3.8f
    ),
    HIGH(
        key = "high",
        label = "高对比度 (+1.0)",
        shortLabel = "高对比",
        description = "最大化前景与背景的对比度（WCAG AAA 级），轮廓鲜明锐利",
        levelValue = 1.0f,
        minTextContrast = 7.5f,
        minControlContrast = 4.5f
    );

    companion object {
        fun fromKey(key: String): ContrastLevel =
            entries.find { it.key.equals(key, ignoreCase = true) } ?: STANDARD
    }
}

enum class UpdateChannel(val key: String, val label: String) {
    RELEASE("release", "Release (正式发布)"),
    ACTION("action", "Action (测试构建)");

    companion object {
        fun fromKey(key: String): UpdateChannel =
            entries.find { it.key.equals(key, ignoreCase = true) } ?: RELEASE
    }
}
