package Akari.NCM.player.core.eq

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Fetches the full OPRA headphone preset catalog ONLINE ONLY and keeps it strictly in memory
 * for the current session. Never persists the full catalog to disk.
 */
class OpraRepository(
    private val client: OkHttpClient = OkHttpClient(),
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
                    val result = runCatching {
                        val jsonl = downloadText(url)
                        val parsed = OpraParser.parseDatabaseJsonl(jsonl)
                        if (parsed.isEmpty()) {
                            throw IOException("OPRA catalog from $url returned 0 valid presets")
                        }
                        parsed
                    }
                    if (result.isSuccess) {
                        val catalog = result.getOrThrow()
                        inMemoryCatalog = catalog
                        return@withContext Result.success(catalog)
                    } else {
                        lastError = result.exceptionOrNull()
                    }
                }
                Result.failure(lastError ?: IOException("Failed to fetch OPRA catalog"))
            }
        }
    }

    fun clearInMemoryCatalog() {
        inMemoryCatalog = null
    }

    fun getCachedCatalogInMemory(): List<OpraHeadphonePreset> = inMemoryCatalog.orEmpty()

    private fun downloadText(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "text/plain, application/x-ndjson, */*")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} when fetching $url")
            }
            return response.body?.string()
                ?: throw IOException("Empty response body from $url")
        }
    }

    companion object {
        const val GITHUB_DATABASE_URL =
            "https://raw.githubusercontent.com/opra-project/OPRA/main/dist/database_v1.jsonl"
        const val ROON_MIRROR_URL =
            "https://opra.roonlabs.net/database_v1.jsonl"
    }
}
