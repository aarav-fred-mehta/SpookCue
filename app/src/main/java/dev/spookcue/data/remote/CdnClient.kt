package dev.spookcue.data.remote

import dev.spookcue.data.model.MovieCatalogItem
import dev.spookcue.data.model.MovieDetails
import dev.spookcue.data.model.MovieSyncData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class VersionInfo(
    val v: Long,
    val updated: String = "",
    val movie_count: Int = 0,
    val scare_count: Int = 0
)

interface CdnClient {
    suspend fun fetchVersion(): Result<VersionInfo>
    suspend fun fetchCatalog(): Result<List<MovieCatalogItem>>
    suspend fun fetchMovieDetails(tmdbId: Int): Result<MovieDetails>
    suspend fun fetchMovieSyncData(tmdbId: Int): Result<MovieSyncData>
}

@Singleton
class CdnClientImpl @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json
) : CdnClient {

    companion object {
        // Prefer Raw GitHub first so daily catalog/calibration pushes show up immediately without CDN lag,
        // then fall back to jsDelivr and GitHub Pages.
        private const val RAW_GITHUB_BASE = "https://raw.githubusercontent.com/aarav-fred-mehta/SpookCue/main/data"
        private const val JSDELIVR_BASE = "https://cdn.jsdelivr.net/gh/aarav-fred-mehta/SpookCue@main/data"
        private const val GITHUB_PAGES_BASE = "https://aarav-fred-mehta.github.io/SpookCue/data"
        // Acoustic hash JSONs are sharded across 10 GitHub Releases (sync-0..sync-9) by `tmdbId % 10`
        // to stay well under per-release asset limits and keep the APK/repo lightweight at $0 cost.
        private const val RELEASES_BASE = "https://github.com/aarav-fred-mehta/SpookCue/releases/download"
        private const val SYNC_RELEASE_SHARDS = 10
    }

    override suspend fun fetchVersion(): Result<VersionInfo> = withContext(Dispatchers.IO) {
        fetchWithFallback("version.json") { body ->
            json.decodeFromString<VersionInfo>(body)
        }
    }

    override suspend fun fetchCatalog(): Result<List<MovieCatalogItem>> = withContext(Dispatchers.IO) {
        fetchWithFallback("catalog.json") { body ->
            json.decodeFromString<List<MovieCatalogItem>>(body)
        }
    }

    override suspend fun fetchMovieDetails(tmdbId: Int): Result<MovieDetails> = withContext(Dispatchers.IO) {
        fetchWithFallback("movies/$tmdbId.json") { body ->
            json.decodeFromString<MovieDetails>(body)
        }
    }

    override suspend fun fetchMovieSyncData(tmdbId: Int): Result<MovieSyncData> = withContext(Dispatchers.IO) {
        val bucket = Math.floorMod(tmdbId, SYNC_RELEASE_SHARDS)
        val releaseUrl = "$RELEASES_BASE/sync-$bucket/$tmdbId.json"
        fetchUrlsWithFallback(listOf(releaseUrl) + buildCdnUrls("sync/$tmdbId.json")) { body ->
            json.decodeFromString<MovieSyncData>(body)
        }
    }

    private fun buildCdnUrls(path: String): List<String> {
        val cacheBuster = System.currentTimeMillis() / 60000
        return listOf(
            "$RAW_GITHUB_BASE/$path?_cb=$cacheBuster",
            "$JSDELIVR_BASE/$path?_cb=$cacheBuster",
            "$GITHUB_PAGES_BASE/$path?_cb=$cacheBuster"
        )
    }

    private fun <T> fetchWithFallback(
        path: String,
        parser: (String) -> T
    ): Result<T> = fetchUrlsWithFallback(buildCdnUrls(path), parser)

    private fun <T> fetchUrlsWithFallback(
        urls: List<String>,
        parser: (String) -> T
    ): Result<T> {
        var lastException: Throwable = IOException("No CDN endpoints attempted")

        for (url in urls) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("Cache-Control", "no-cache")
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string() ?: throw IOException("Empty response body from $url")
                        return Result.success(parser(body))
                    } else {
                        lastException = IOException("HTTP ${response.code} from $url")
                    }
                }
            } catch (e: Exception) {
                lastException = e
            }
        }
        return Result.failure(lastException)
    }
}
