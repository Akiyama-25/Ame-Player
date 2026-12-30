package Akari.NCM.player.core.eq

import Akari.NCM.player.core.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Fetches the full OPRA headphone preset catalog ONLINE ONLY and keeps it strictly in memory
 * for the current session. Never persists the full catalog to disk.
 */
class OpraRepository(
    private val client: OkHttpClient = defaultHttpClient(),
    private val primaryUrl: String = GITHUB_DATABASE_URL,
    private val fallbackUrl: String? = ROON_MIRROR_URL
) {
    private val mutex = Mutex()

    @Volatile
    private var inMemoryCatalog: List<OpraHeadphonePreset>? = null

    suspend fun fetchOnlineCatalog(forceRefresh: Boolean = false): Result<List<OpraHeadphonePreset>> {
        if (!forceRefresh) {
            inMemoryCatalog?.let { return Result.success(it) }
        }
        return mutex.withLock {
            if (!forceRefresh) {
                inMemoryCatalog?.let { return@withLock Result.success(it) }
            }
            withContext(Dispatchers.IO) {
                val urls = listOfNotNull(primaryUrl, fallbackUrl?.takeIf { it != primaryUrl })
                var lastError: Throwable? = null
                for (url in urls) {
                    val startMs = System.currentTimeMillis()
                    AppLogger.i(TAG, "Fetching OPRA catalog from $url (forceRefresh=$forceRefresh)")
                    val result = runCatching {
                        val parsed = downloadAndParse(url)
                        if (parsed.isEmpty()) {
                            throw IOException("OPRA catalog from $url returned 0 valid presets")
                        }
                        parsed
                    }
                    val costMs = System.currentTimeMillis() - startMs
                    if (result.isSuccess) {
                        val catalog = result.getOrThrow()
                        inMemoryCatalog = catalog
                        AppLogger.i(TAG, "Loaded ${catalog.size} OPRA presets from $url in ${costMs}ms")
                        return@withContext Result.success(catalog)
                    } else {
                        lastError = result.exceptionOrNull()
                        AppLogger.w(TAG, "Failed to load OPRA catalog from $url (${costMs}ms): ${lastError?.message}")
                    }
                }
                val finalError = lastError ?: IOException("Failed to fetch OPRA catalog")
                AppLogger.e(TAG, "All OPRA catalog endpoints failed: ${finalError.message}", finalError)
                Result.failure(finalError)
            }
        }
    }

    fun clearInMemoryCatalog() {
        inMemoryCatalog = null
    }

    fun getCachedCatalogInMemory(): List<OpraHeadphonePreset> = inMemoryCatalog.orEmpty()

    private fun downloadAndParse(url: String): List<OpraHeadphonePreset> {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "text/plain, application/x-ndjson, */*")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} when fetching $url")
            }
            val body = response.body ?: throw IOException("Empty response body from $url")
            return body.charStream().buffered(64 * 1024).use { reader ->
                OpraParser.parseDatabaseJsonl(reader)
            }
        }
    }

    companion object {
        private const val TAG = "AME_OPRA"

        const val GITHUB_DATABASE_URL =
            "https://raw.githubusercontent.com/opra-project/OPRA/main/dist/database_v1.jsonl"
        const val ROON_MIRROR_URL =
            "https://opra.roonlabs.net/database_v1.jsonl"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
