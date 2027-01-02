package Akari.NCM.player.data

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.AudioFormat
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaylistSourceType
import Akari.NCM.player.core.loudness.AudioTagLoudnessParser
import Akari.NCM.player.core.loudness.LoudnessData
import Akari.NCM.player.core.loudness.LoudnessSource
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * 未来队列音量均衡预加载状态快照
 */
data class LoudnessPrefetchStatus(
    val prefetchedCount: Int = 0,
    val totalCount: Int = 0,
    val maxCount: Int = ThemePrefs.LOUDNESS_PREFETCH_COUNT_DEFAULT,
    val upcomingAverageLufs: Float? = null,
    val isEnabled: Boolean = maxCount > 0,
    val isPrefetching: Boolean = false
) {
    companion object {
        fun disabled(): LoudnessPrefetchStatus = LoudnessPrefetchStatus(
            prefetchedCount = 0,
            totalCount = 0,
            maxCount = 0,
            upcomingAverageLufs = null,
            isEnabled = false,
            isPrefetching = false
        )
    }
}

/**
 * 管理与缓存所有在线与本地曲目的 EBU R128 / ITU-R BS.1770 综合响度特征
 *
 * P0 持久化：基于本地 SQLite 缓存表（主键 (sourcePlatform, songId, qualityLevel, fileSignature)，LRU 上限 10,000 条）
 * Tier 1：优先采纳有效非零服务端元数据（/song/url/v1 gain/peak 及 /song/detail、/song/music/detail 分音质 vd），
 *        严格过滤试听截断片段（freeTrialInfo != null）以及绝对值 <= 0.001 的无效占位值。
 */
@Singleton
class LoudnessManager @Inject constructor(
    private val context: Context,
    private val ncmApi: NcmApi
) {
    companion object {
        private const val TAG = "AME_LOUDNESS"
        private const val LEGACY_PREF_NAME = "ame_loudness_cache"
        private const val MIN_VALID_ONLINE_GAIN_DB = 0.001f
        const val PREFETCH_INTER_TRACK_DELAY_MS = 120L
        const val PLATFORM_NETEASE = "netease"
        const val PLATFORM_NETEASE_MV = "netease_mv"
        const val PLATFORM_LOCAL = "local"
    }

    private val legacyPrefs by lazy {
        context.getSharedPreferences(LEGACY_PREF_NAME, Context.MODE_PRIVATE)
    }

    internal val cacheDb by lazy {
        LoudnessCacheDatabase(context)
    }

    // 内存高速缓存 (canonical composite key 及 songId -> LoudnessData)
    private val memoryCache = ConcurrentHashMap<String, LoudnessData>()

    // NCM 本地文件 id -> 网易云 musicId 映射缓存
    private val ncmMusicIdCache = ConcurrentHashMap<String, String>()

    private val _prefetchStatus = MutableStateFlow(
        LoudnessPrefetchStatus(maxCount = ThemePrefs.loudnessPrefetchCount)
    )
    val prefetchStatus: StateFlow<LoudnessPrefetchStatus> = _prefetchStatus.asStateFlow()

    @Volatile
    private var activePrefetchJob: Job? = null

    private val prefetchGeneration = AtomicLong(0L)

    init {
        loadPersistedCache()
    }

    private fun loadPersistedCache() {
        try {
            // 1. 兼容迁移旧版 SharedPreferences 有效缓存至 SQLite
            val legacyAll = legacyPrefs.all
            if (legacyAll.isNotEmpty()) {
                for ((key, value) in legacyAll) {
                    if (value is String) {
                        val parts = value.split(",")
                        if (parts.size >= 3) {
                            val lufs = parts[0].toFloatOrNull()
                            val peak = parts[1].toFloatOrNull()
                            val src = runCatching { LoudnessSource.valueOf(parts[2]) }.getOrDefault(LoudnessSource.BS1770_SCAN)
                            if (lufs != null && peak != null && src.isKnownValid) {
                                val isLegacyZeroPlaceholder = src == LoudnessSource.NETEASE_ONLINE &&
                                    abs(lufs + 14.0f) <= 0.0015f &&
                                    abs(peak - 1.0f) <= 0.001f
                                if (!isLegacyZeroPlaceholder) {
                                    val data = LoudnessData(lufs, peak, src)
                                    val platform = if (src == LoudnessSource.REPLAYGAIN_TAG) PLATFORM_LOCAL else PLATFORM_NETEASE
                                    cacheDb.put(platform, key, "", "", data)
                                }
                            }
                        }
                    }
                }
                legacyPrefs.edit().clear().apply()
            }

            // 2. 预热最近访问记录到内存表实现 P0 零毫秒同步命中
            val records = cacheDb.getAllRecent(limit = 3000)
            for (rec in records) {
                val compositeKey = LoudnessCacheDatabase.buildCacheKey(
                    rec.sourcePlatform,
                    rec.songId,
                    rec.qualityLevel,
                    rec.fileSignature
                )
                putMemoryIfHigherOrEqual(compositeKey, rec.loudnessData)
                putMemoryIfHigherOrEqual(rec.songId, rec.loudnessData)
            }
            AppLogger.d(TAG, "Loaded ${records.size} cached loudness profiles from SQLite (P0)")
        } catch (e: Exception) {
            AppLogger.w(TAG, "Failed to load persisted loudness cache: ${e.message}")
        }
    }

    private fun putMemoryIfHigherOrEqual(key: String, data: LoudnessData) {
        val existing = memoryCache[key]
        if (existing == null || existing.source.priority <= data.source.priority) {
            memoryCache[key] = data
        }
    }

    private fun isLocalComputedSource(source: LoudnessSource): Boolean {
        return source == LoudnessSource.SPARSE_RANGE_SCAN ||
            source == LoudnessSource.BS1770_SCAN ||
            source == LoudnessSource.FAST_PREVIEW_SCAN
    }

    /**
     * 同步高速读取内存中已有的曲目响度缓存（P0 零毫秒命中，用于切歌瞬间无延迟增益预置）
     */
    fun getCachedLoudnessSync(
        media: PlayableMedia,
        qualityLevel: String = "",
        fileSignature: String = "",
        sourceType: PlaylistSourceType = PlaylistSourceType.NONE
    ): LoudnessData? {
        val platform = if (media is PlayableMedia.Online) PLATFORM_NETEASE else PLATFORM_LOCAL
        val localPlaylistOnly = sourceType == PlaylistSourceType.LOCAL

        fun acceptRecord(data: LoudnessData?): LoudnessData? {
            if (data == null || !data.source.isKnownValid) return null
            if (localPlaylistOnly && !isLocalComputedSource(data.source)) return null
            return data
        }

        if (qualityLevel.isNotBlank() || fileSignature.isNotBlank()) {
            val exactKey = LoudnessCacheDatabase.buildCacheKey(platform, media.id, qualityLevel, fileSignature)
            acceptRecord(memoryCache[exactKey])?.let { return it }
            // 同步查一次 SQLite 以保证冷启动精确命中
            acceptRecord(cacheDb.get(platform, media.id, qualityLevel, fileSignature)?.loudnessData)?.let { rec ->
                putMemoryIfHigherOrEqual(exactKey, rec)
                putMemoryIfHigherOrEqual(media.id, rec)
                return rec
            }
        }

        acceptRecord(memoryCache[media.id])?.let { return it }

        // 仅在云端歌单或未指定来源时，允许通过 NCM musicId 复用云端响度缓存；本地歌单不读取云端均衡值
        if (!localPlaylistOnly && media is PlayableMedia.LocalNcm) {
            val cloudSongId = media.id.toLongOrNull()?.takeIf { it > 0L }?.toString() ?: ncmMusicIdCache[media.id]
            if (cloudSongId != null) {
                acceptRecord(memoryCache[cloudSongId])?.let { return it }
                acceptRecord(cacheDb.get(PLATFORM_NETEASE, cloudSongId)?.loudnessData)?.let { rec ->
                    putMemoryIfHigherOrEqual(cloudSongId, rec)
                    putMemoryIfHigherOrEqual(media.id, rec)
                    return rec
                }
            }
        }

        // 降级查一次数据库基础 songId 记录，确保冷启动能够命中非精确键缓存
        acceptRecord(cacheDb.get(platform, media.id)?.loudnessData)?.let { rec ->
            putMemoryIfHigherOrEqual(media.id, rec)
            return rec
        }
        return null
    }

    /**
     * 按平台与媒体键查询 P0 响度缓存（用于 MV 等非 PlayableMedia 资源复用 SQLite / 内存缓存）。
     */
    fun getCachedLoudnessByKey(
        sourcePlatform: String,
        mediaId: String,
        qualityLevel: String = "",
        fileSignature: String = ""
    ): LoudnessData? {
        val compositeKey = LoudnessCacheDatabase.buildCacheKey(sourcePlatform, mediaId, qualityLevel, fileSignature)
        memoryCache[compositeKey]?.takeIf { it.source.isKnownValid }?.let { return it }
        cacheDb.get(sourcePlatform, mediaId, qualityLevel, fileSignature)?.loudnessData
            ?.takeIf { it.source.isKnownValid }
            ?.let { rec ->
                putMemoryIfHigherOrEqual(compositeKey, rec)
                putMemoryIfHigherOrEqual(mediaId, rec)
                return rec
            }
        return memoryCache[mediaId]?.takeIf { it.source.isKnownValid }
    }

    /**
     * 保存并持久化曲目综合响度数据至 SQLite LRU 缓存表
     * 按置信度分级保护：禁止低优先级初判覆盖高优先级稀疏抽样 / 全曲锁定数据。
     */
    fun saveLoudness(
        mediaId: String,
        data: LoudnessData,
        sourcePlatform: String = PLATFORM_NETEASE,
        qualityLevel: String = "",
        fileSignature: String = ""
    ) {
        if (!data.source.isKnownValid || data.source == LoudnessSource.QUEUE_AVERAGE) return

        val compositeKey = LoudnessCacheDatabase.buildCacheKey(sourcePlatform, mediaId, qualityLevel, fileSignature)
        val existingComposite = memoryCache[compositeKey]
        if (existingComposite != null && existingComposite.source.priority > data.source.priority) {
            return
        }
        val existingBase = memoryCache[mediaId]
        if (qualityLevel.isBlank() && fileSignature.isBlank() &&
            existingBase != null && existingBase.source.priority > data.source.priority
        ) {
            return
        }

        memoryCache[compositeKey] = data
        putMemoryIfHigherOrEqual(mediaId, data)
        // 仅将已验证的 Tier 1 元数据、Tier 2 稀疏/全曲扫描与中段多点初判持久化至 SQLite；
        // 避免将 0.8s 瞬时前奏初判 / 实时 AGC 中间态固化进 P0 数据库污染后续播放。
        val shouldPersistToDb = data.source.isFinalLocked || data.source == LoudnessSource.FAST_PREVIEW_SCAN
        if (!shouldPersistToDb) return
        try {
            cacheDb.put(
                sourcePlatform = sourcePlatform,
                songId = mediaId,
                qualityLevel = qualityLevel,
                fileSignature = fileSignature,
                data = data
            )
            AppLogger.d(
                TAG,
                "Saved loudness (P0 SQLite) songId=$mediaId [$sourcePlatform/$qualityLevel/$fileSignature]: " +
                    "${data.integratedLufs} LUFS, peak=${data.peakDb} dBTP (${data.source.label})"
            )
        } catch (e: Exception) {
            AppLogger.w(TAG, "Failed to persist loudness for mediaId=$mediaId: ${e.message}")
        }
    }

    /**
     * Tier 1：注册随在线音频链接与歌曲/音质详情返回的云端响度与峰值特征。
     * - 试听截断片段（isFreeTrial = true）强制拒绝，立即降级至 Tier 2/3；
     * - 过滤缺失、null 以及 |value| <= 0.001（含 0 / -0.0 / -2.0E-4）占位值；
     * - 优先采纳 /song/url/v1 的有效 gain；若 gain 无效则采用 /song/detail 或 /song/music/detail 对应档位 vd。
     */
    fun registerOnlineLoudness(
        songId: String,
        gainDb: Float?,
        peak: Float?,
        vdDb: Float? = null,
        isFreeTrial: Boolean = false,
        qualityLevel: String = "",
        fileSignature: String = ""
    ): LoudnessData? {
        if (isFreeTrial) {
            AppLogger.d(TAG, "Rejecting Tier 1 online loudness for free-trial snippet songId=$songId")
            return null
        }

        val validGain = gainDb?.takeIf { !it.isNaN() && !it.isInfinite() && abs(it) > MIN_VALID_ONLINE_GAIN_DB }
        val validVd = vdDb?.takeIf { !it.isNaN() && !it.isInfinite() && abs(it) > MIN_VALID_ONLINE_GAIN_DB }

        val chosenReferenceLufs: Float
        val chosenGainDb: Float
        val chosenSource: LoudnessSource
        when {
            validGain != null -> {
                // 实测验证（ハテ -8.7 LUFS gain=-9.2841、Clair De Lune -22.6 LUFS gain=+4.68）：
                // /song/url/v1 返回的 gain 参考基准为 -18.0 LUFS (ReplayGain 2.0 / BS.1770)
                chosenReferenceLufs = NcmApi.NETEASE_GAIN_REFERENCE_LUFS
                chosenGainDb = validGain
                chosenSource = LoudnessSource.NETEASE_ONLINE
            }
            validVd != null -> {
                // NcmApi.normalizeNeteaseVdToDb 已将 l/m/h/sq/hr/sk 及 je/jm/db 统一校准至 -14.0 LUFS 基准
                chosenReferenceLufs = NcmApi.NETEASE_VD_REFERENCE_LUFS
                chosenGainDb = validVd
                chosenSource = LoudnessSource.NETEASE_VD
            }
            else -> {
                AppLogger.d(TAG, "Ignoring missing or placeholder online gain/vd (gain=$gainDb, vd=$vdDb) for songId=$songId -> downgrade to Tier 2")
                return null
            }
        }

        val compositeKey = LoudnessCacheDatabase.buildCacheKey(PLATFORM_NETEASE, songId, qualityLevel, fileSignature)
        val existing = memoryCache[compositeKey] ?: memoryCache[songId]
        if (existing != null &&
            (existing.source == LoudnessSource.BS1770_SCAN || existing.source == LoudnessSource.SPARSE_RANGE_SCAN)
        ) {
            return existing
        }

        val integrated = (chosenReferenceLufs - chosenGainDb).coerceIn(-70.0f, 0.0f)
        val safePeak = peak?.takeIf { !it.isNaN() && !it.isInfinite() && it > 0.0001f } ?: 1.0f
        val data = LoudnessData(
            integratedLufs = integrated,
            truePeak = safePeak,
            source = chosenSource
        )
        saveLoudness(
            mediaId = songId,
            data = data,
            sourcePlatform = PLATFORM_NETEASE,
            qualityLevel = qualityLevel,
            fileSignature = fileSignature
        )
        return data
    }

    /**
     * 计算未来队列曲目的平均响度（LUFS）与已就绪数量
     */
    fun computeUpcomingAverageLoudness(
        upcomingTracks: List<PlayableMedia>,
        sourceType: PlaylistSourceType = PlaylistSourceType.NONE
    ): Pair<Float?, Int> {
        if (upcomingTracks.isEmpty()) return null to 0
        val readyLufs = upcomingTracks.mapNotNull { track ->
            getCachedLoudnessSync(track, sourceType = sourceType)?.integratedLufs
        }
        val avg = if (readyLufs.isNotEmpty()) readyLufs.average().toFloat() else null
        return avg to readyLufs.size
    }

    /**
     * 解析并钳制音量均衡预加载曲目数量（0 表示禁用，最大 20 首）
     */
    fun resolvePrefetchLimit(requestedCount: Int = ThemePrefs.loudnessPrefetchCount): Int {
        return requestedCount.coerceIn(
            ThemePrefs.LOUDNESS_PREFETCH_COUNT_MIN,
            ThemePrefs.LOUDNESS_PREFETCH_COUNT_MAX
        )
    }

    /**
     * 按配置上限截取待预加载的未来队列曲目；上限为 0 时返回空列表（禁用预加载）。
     */
    fun selectTracksForPrefetch(
        upcomingTracks: List<PlayableMedia>,
        maxCount: Int = ThemePrefs.loudnessPrefetchCount
    ): List<PlayableMedia> {
        val limit = resolvePrefetchLimit(maxCount)
        if (limit <= 0 || upcomingTracks.isEmpty()) return emptyList()
        return upcomingTracks.take(limit)
    }

    /**
     * 取消当前正在进行的队列响度预加载，并重置预加载状态。
     */
    fun cancelPrefetch(maxCount: Int = resolvePrefetchLimit()) {
        val safeMax = resolvePrefetchLimit(maxCount)
        prefetchGeneration.incrementAndGet()
        activePrefetchJob?.cancel()
        activePrefetchJob = null
        _prefetchStatus.value = if (safeMax <= 0) {
            LoudnessPrefetchStatus.disabled()
        } else {
            LoudnessPrefetchStatus(
                prefetchedCount = 0,
                totalCount = 0,
                maxCount = safeMax,
                upcomingAverageLufs = null,
                isEnabled = true,
                isPrefetching = false
            )
        }
    }

    /**
     * 按用户配置的预加载曲目数量（0..20）启动或禁用未来队列曲目的后台响度预加载：
     * - 当 [prefetchCount] == 0 或 [normalizationEnabled] == false 时：彻底禁用预加载，取消进行中的任务，清空状态且不启动后台协程；
     * - 当 [prefetchCount] 在 1..20 时：串行节流预加载最多 [prefetchCount] 首曲目，队列变化或设置修改时随时可取消。
     *
     * @return 启动的后台预加载 [Job]；若被禁用或无待预加载曲目则返回 null。
     */
    fun prefetchUpcomingTracks(
        scope: CoroutineScope,
        upcomingTracks: List<PlayableMedia>,
        sourceType: PlaylistSourceType = PlaylistSourceType.NONE,
        normalizationEnabled: Boolean = ThemePrefs.volumeNormalizationEnabled,
        prefetchCount: Int = ThemePrefs.loudnessPrefetchCount,
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
        interTrackDelayMs: Long = PREFETCH_INTER_TRACK_DELAY_MS,
        onStatusUpdated: ((LoudnessPrefetchStatus) -> Unit)? = null,
        prefetchSingleTrack: suspend (PlayableMedia) -> LoudnessData?
    ): Job? {
        val generation = prefetchGeneration.incrementAndGet()
        activePrefetchJob?.cancel()
        activePrefetchJob = null

        val effectiveLimit = resolvePrefetchLimit(prefetchCount)
        if (!normalizationEnabled || effectiveLimit <= 0) {
            val disabledStatus = LoudnessPrefetchStatus(
                prefetchedCount = 0,
                totalCount = 0,
                maxCount = if (normalizationEnabled) 0 else effectiveLimit,
                upcomingAverageLufs = null,
                isEnabled = false,
                isPrefetching = false
            )
            _prefetchStatus.value = disabledStatus
            onStatusUpdated?.invoke(disabledStatus)
            return null
        }

        val targets = selectTracksForPrefetch(upcomingTracks, effectiveLimit)
        val (initialAvg, initialReady) = computeUpcomingAverageLoudness(targets, sourceType)
        if (targets.isEmpty()) {
            val emptyStatus = LoudnessPrefetchStatus(
                prefetchedCount = 0,
                totalCount = 0,
                maxCount = effectiveLimit,
                upcomingAverageLufs = null,
                isEnabled = true,
                isPrefetching = false
            )
            _prefetchStatus.value = emptyStatus
            onStatusUpdated?.invoke(emptyStatus)
            return null
        }

        val initialStatus = LoudnessPrefetchStatus(
            prefetchedCount = initialReady,
            totalCount = targets.size,
            maxCount = effectiveLimit,
            upcomingAverageLufs = initialAvg,
            isEnabled = true,
            isPrefetching = true
        )
        _prefetchStatus.value = initialStatus
        onStatusUpdated?.invoke(initialStatus)

        val job = scope.launch(dispatcher) {
            for ((index, track) in targets.withIndex()) {
                if (!isActive || prefetchGeneration.get() != generation) break
                val wasCachedBefore = getCachedLoudnessSync(track, sourceType = sourceType) != null
                try {
                    val fetched = prefetchSingleTrack(track)
                    if (fetched != null && getCachedLoudnessSync(track, sourceType = sourceType) == null) {
                        val platform = if (track is PlayableMedia.Online) PLATFORM_NETEASE else PLATFORM_LOCAL
                        saveLoudness(
                            mediaId = track.id,
                            data = fetched,
                            sourcePlatform = platform
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLogger.w(TAG, "Prefetch loudness failed for songId=${track.id}: ${e.message}")
                }
                if (!isActive || prefetchGeneration.get() != generation) break

                val (avg, readyCount) = computeUpcomingAverageLoudness(targets, sourceType)
                val stepStatus = LoudnessPrefetchStatus(
                    prefetchedCount = readyCount,
                    totalCount = targets.size,
                    maxCount = effectiveLimit,
                    upcomingAverageLufs = avg,
                    isEnabled = true,
                    isPrefetching = index < targets.lastIndex
                )
                if (prefetchGeneration.get() == generation) {
                    _prefetchStatus.value = stepStatus
                    onStatusUpdated?.invoke(stepStatus)
                }

                // 对实际发起网络或解码扫描的曲目温和节流，避免最多 20 首预加载时产生高频并发抖动
                if (!wasCachedBefore && interTrackDelayMs > 0L && index < targets.lastIndex) {
                    delay(interTrackDelayMs)
                }
            }
            if (isActive && prefetchGeneration.get() == generation) {
                val (finalAvg, finalReady) = computeUpcomingAverageLoudness(targets, sourceType)
                val finalStatus = LoudnessPrefetchStatus(
                    prefetchedCount = finalReady,
                    totalCount = targets.size,
                    maxCount = effectiveLimit,
                    upcomingAverageLufs = finalAvg,
                    isEnabled = true,
                    isPrefetching = false
                )
                _prefetchStatus.value = finalStatus
                onStatusUpdated?.invoke(finalStatus)
                AppLogger.d(
                    TAG,
                    "Prefetched ${finalStatus.prefetchedCount}/${finalStatus.totalCount} (limit=$effectiveLimit) upcoming tracks, avgLufs=${finalStatus.upcomingAverageLufs}"
                )
            }
        }
        activePrefetchJob = job
        return job
    }

    /**
     * 异步获取曲目的已知响度数据：
     * - 本地歌单（PlaylistSourceType.LOCAL）：不读取云端均衡值与内嵌云端 ID，仅复用本地已计算缓存（SPARSE_RANGE_SCAN / BS1770_SCAN），
     *   未命中则返回 null 由 Tier 2 本地计算。
     * - 云端歌单（PlaylistSourceType.ONLINE）：
     *   1. 若存在本地文件，优先读取本地文件自身内嵌响度标签（ReplayGain / R128 / SoundCheck）；
     *   2. 其次按精确云端歌曲 ID 读取云端音量均衡值（缓存或 /song/music/detail & /v3/song/detail 分音质 vd）；
     *   3. 最后复用本地已计算缓存或返回 null 交由 Tier 2 本地计算。
     */
    suspend fun getLoudness(
        media: PlayableMedia,
        qualityLevel: String = "",
        fileSignature: String = "",
        sourceType: PlaylistSourceType = PlaylistSourceType.NONE
    ): LoudnessData? = withContext(Dispatchers.IO) {
        val effectiveSource = when (sourceType) {
            PlaylistSourceType.ONLINE -> PlaylistSourceType.ONLINE
            PlaylistSourceType.LOCAL -> PlaylistSourceType.LOCAL
            PlaylistSourceType.NONE -> if (media is PlayableMedia.Online) PlaylistSourceType.ONLINE else PlaylistSourceType.LOCAL
        }
        val platform = if (media is PlayableMedia.Online) PLATFORM_NETEASE else PLATFORM_LOCAL

        // === 本地歌单：音量均衡值仍本地计算（仅接受本地已计算结果，绝不读云端） ===
        if (effectiveSource == PlaylistSourceType.LOCAL) {
            getCachedLoudnessSync(media, qualityLevel, fileSignature, PlaylistSourceType.LOCAL)?.let { return@withContext it }
            cacheDb.get(platform, media.id, qualityLevel, fileSignature)?.loudnessData
                ?.takeIf { isLocalComputedSource(it.source) }
                ?.let { persisted ->
                    val key = LoudnessCacheDatabase.buildCacheKey(platform, media.id, qualityLevel, fileSignature)
                    putMemoryIfHigherOrEqual(key, persisted)
                    putMemoryIfHigherOrEqual(media.id, persisted)
                    return@withContext persisted
                }
            return@withContext null
        }

        // === 云端歌单 ===
        when (media) {
            is PlayableMedia.Online -> {
                getCachedLoudnessSync(media, qualityLevel, fileSignature, PlaylistSourceType.ONLINE)?.let { return@withContext it }
                cacheDb.get(PLATFORM_NETEASE, media.id, qualityLevel, fileSignature)?.loudnessData?.let { persisted ->
                    val key = LoudnessCacheDatabase.buildCacheKey(PLATFORM_NETEASE, media.id, qualityLevel, fileSignature)
                    putMemoryIfHigherOrEqual(key, persisted)
                    putMemoryIfHigherOrEqual(media.id, persisted)
                    return@withContext persisted
                }
                null
            }
            is PlayableMedia.LocalNcm -> {
                val uri = Uri.parse(media.uri)
                val localCacheKey = LoudnessCacheDatabase.buildCacheKey(PLATFORM_LOCAL, media.id, qualityLevel, fileSignature)
                val cachedLocal = memoryCache[localCacheKey]
                    ?: cacheDb.get(PLATFORM_LOCAL, media.id, qualityLevel, fileSignature)?.loudnessData

                // 若本地已有 REPLAYGAIN_TAG（本地自身元数据）直接零延迟命中
                if (cachedLocal != null && cachedLocal.source == LoudnessSource.REPLAYGAIN_TAG) {
                    putMemoryIfHigherOrEqual(localCacheKey, cachedLocal)
                    return@withContext cachedLocal
                }

                // 第 1 优先：读取本地文件自身的内嵌响度元数据标签（ReplayGain / R128 / SoundCheck）
                val tagData = if (media.isNcm) {
                    AudioTagLoudnessParser.extractNcmLoudness(context, uri)
                } else {
                    AudioTagLoudnessParser.extractLoudness(context, uri)
                }
                if (tagData != null) {
                    AppLogger.i(TAG, "Cloud playlist loaded local embedded loudness tag for '${media.title}': ${tagData.integratedLufs} LUFS, peak=${tagData.peakDb} dBTP")
                    saveLoudness(media.id, tagData, sourcePlatform = PLATFORM_LOCAL, qualityLevel = "local", fileSignature = fileSignature)
                    return@withContext tagData
                }

                // 第 2 优先：按精确云端歌曲 ID 读取云端音量均衡值（缓存或 /song/music/detail & /v3/song/detail vd）
                val cloudSongId = resolveCloudSongIdForLocal(media, uri)
                if (!cloudSongId.isNullOrBlank()) {
                    val cachedCloud = memoryCache[cloudSongId]?.takeIf {
                        it.source == LoudnessSource.NETEASE_ONLINE || it.source == LoudnessSource.NETEASE_VD
                    } ?: cacheDb.get(PLATFORM_NETEASE, cloudSongId)?.loudnessData?.takeIf {
                        it.source == LoudnessSource.NETEASE_ONLINE || it.source == LoudnessSource.NETEASE_VD
                    }
                    if (cachedCloud != null) {
                        AppLogger.i(TAG, "Cloud playlist matched cached cloud loudness for local file '${media.title}' (songId=$cloudSongId): ${cachedCloud.integratedLufs} LUFS")
                        return@withContext cachedCloud
                    }

                    val qualityHint = if (media.format == AudioFormat.FLAC) "lossless" else "exhigh"
                    val vdDb = withTimeoutOrNull(1800L) {
                        ncmApi.getSongQualityVd(cloudSongId, qualityHint)
                    }
                    if (vdDb != null) {
                        val registered = registerOnlineLoudness(
                            songId = cloudSongId,
                            gainDb = null,
                            peak = null,
                            vdDb = vdDb,
                            isFreeTrial = false,
                            qualityLevel = qualityHint
                        )
                        if (registered != null) {
                            AppLogger.i(TAG, "Cloud playlist fetched cloud vd loudness for local file '${media.title}' (songId=$cloudSongId): ${registered.integratedLufs} LUFS")
                            return@withContext registered
                        }
                    }
                }

                // 第 3 优先：复用已缓存的本地计算结果（否则返回 null 由 Tier 2 本地计算）
                if (cachedLocal != null && isLocalComputedSource(cachedLocal.source)) {
                    putMemoryIfHigherOrEqual(localCacheKey, cachedLocal)
                    return@withContext cachedLocal
                }

                null
            }
        }
    }

    private fun resolveCloudSongIdForLocal(media: PlayableMedia.LocalNcm, uri: Uri): String? {
        val idAsLong = media.id.toLongOrNull()
        if (idAsLong != null && idAsLong > 0L) return media.id
        if (media.isNcm) {
            ncmMusicIdCache[media.id]?.let { return it }
            val ncmMeta = NcmDataSource.scanMetadata(context.contentResolver, uri)
            val musicId = ncmMeta?.first?.musicId?.takeIf { it > 0L }?.toString()
            if (musicId != null) {
                ncmMusicIdCache[media.id] = musicId
                return musicId
            }
        }
        return null
    }
}