package Akari.NCM.player.data

import Akari.NCM.player.core.AppLogger
import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 独立视频缓存管理器（与音频 audioCache 物理隔离，默认上限 300MB LRU）。
 * 供「独立 MV 播放页」与「播放页动态背景」共同复用，相同清晰度可直接命中缓存秒开。
 */
@UnstableApi
@Singleton
class VideoCacheManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionManager: UserSessionManager
) {
    private val cacheLock = Any()
    private val cacheDir: File = File(context.cacheDir, VIDEO_CACHE_DIR_NAME)
    private var simpleCache: SimpleCache? = null
    private var databaseProvider: StandaloneDatabaseProvider? = null

    fun getOrCreateCache(): SimpleCache {
        synchronized(cacheLock) {
            simpleCache?.let { return it }
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            val maxBytes = sessionManager.getVideoCacheMaxMb().toLong().coerceIn(50L, 2048L) * 1024L * 1024L
            val dbProvider = databaseProvider ?: StandaloneDatabaseProvider(context).also {
                databaseProvider = it
            }
            return SimpleCache(
                cacheDir,
                LeastRecentlyUsedCacheEvictor(maxBytes),
                dbProvider
            ).also {
                simpleCache = it
            }
        }
    }

    fun createVideoMediaSourceFactory(context: Context = this.context): MediaSource.Factory {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(12_000)
            .setReadTimeoutMs(20_000)

        val cacheDataSourceFactory = CacheDataSource.Factory()
            .setCache(getOrCreateCache())
            .setUpstreamDataSourceFactory(httpFactory)
            .setCacheKeyFactory { dataSpec ->
                dataSpec.key?.takeIf { it.isNotBlank() } ?: dataSpec.uri.toString()
            }
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        return DefaultMediaSourceFactory(context)
            .setDataSourceFactory(cacheDataSourceFactory)
    }

    fun getCacheSizeBytes(): Long {
        return synchronized(cacheLock) {
            simpleCache?.cacheSpace ?: calculateDirSize(cacheDir)
        }
    }

    fun clearCache(): Long {
        return synchronized(cacheLock) {
            val before = simpleCache?.cacheSpace ?: calculateDirSize(cacheDir)
            runCatching {
                simpleCache?.let { cache ->
                    val keys = cache.keys.toList()
                    for (key in keys) {
                        cache.removeResource(key)
                    }
                } ?: run {
                    if (cacheDir.exists()) {
                        cacheDir.listFiles()?.forEach { it.deleteRecursively() }
                    }
                }
            }.onFailure { e ->
                AppLogger.w("[AME_VIDEO_CACHE]", "clearCache failed: ${e.message}")
            }
            before
        }
    }

    fun release() {
        synchronized(cacheLock) {
            runCatching { simpleCache?.release() }
            simpleCache = null
        }
    }

    private fun calculateDirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    companion object {
        const val VIDEO_CACHE_DIR_NAME = "video_cache"
        const val DEFAULT_CACHE_MAX_MB = 300

        fun buildMvCacheKey(mvId: Long, resolution: Int): String = "mv:$mvId@$resolution"

        fun buildDynamicCoverCacheKey(songId: String): String = "dcover:$songId"
    }
}
