package dev.spookcue.data.repository

import dev.spookcue.data.local.AssetLoader
import dev.spookcue.data.local.MovieDao
import dev.spookcue.data.local.MovieEntity
import dev.spookcue.data.local.SyncedMovieTimestamp
import dev.spookcue.data.model.AudioHashEntry
import dev.spookcue.data.model.JumpScare
import dev.spookcue.data.model.MovieCatalogItem
import dev.spookcue.data.model.MovieDetails
import dev.spookcue.data.model.MovieSyncData
import dev.spookcue.data.remote.CdnClient
import dev.spookcue.data.remote.VersionInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MovieRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    private lateinit var fakeMovieDao: FakeMovieDao
    private lateinit var fakeAssetLoader: FakeAssetLoader
    private lateinit var fakeCdnClient: FakeCdnClient
    private lateinit var repository: MovieRepositoryImpl

    private val testCatalog = listOf(
        MovieCatalogItem(
            tmdbId = 138843,
            title = "The Conjuring",
            releaseYear = 2013,
            runtimeMinutes = 112,
            scareCount = 12,
            posterPath = "/conjuring.jpg",
            hasAcousticSync = true,
            syncType = "audio_hash"
        ),
        MovieCatalogItem(
            tmdbId = 58138,
            title = "Insidious",
            releaseYear = 2010,
            runtimeMinutes = 103,
            scareCount = 14,
            posterPath = "/insidious.jpg",
            hasAcousticSync = true,
            syncType = "audio_hash"
        )
    )

    private val testConjuringDetails = MovieDetails(
        tmdbId = 138843,
        title = "The Conjuring",
        releaseYear = 2013,
        runtimeMinutes = 112,
        syncType = "audio_hash",
        scares = listOf(
            JumpScare(
                id = "scare_01",
                resolvedTimeMs = 1245000,
                type = "major",
                description = "Clap clap in cellar"
            )
        )
    )

    private val testConjuringSyncData = MovieSyncData(
        tmdbId = 138843,
        type = "audio_hash",
        audioHashes = listOf(
            AudioHashEntry(h = 1001, t = 1240800L)
        )
    )

    @Before
    fun setup() {
        fakeMovieDao = FakeMovieDao()
        fakeAssetLoader = FakeAssetLoader(
            catalog = testCatalog,
            detailsMap = mapOf(138843 to testConjuringDetails),
            syncMap = mapOf(138843 to testConjuringSyncData)
        )
        fakeCdnClient = FakeCdnClient()

        repository = MovieRepositoryImpl(
            context = null,
            movieDao = fakeMovieDao,
            assetLoader = fakeAssetLoader,
            cdnClient = fakeCdnClient,
            deltaSyncManager = null,
            json = json,
            ioDispatcher = Dispatchers.Unconfined
        )
        repository.storageDir = tempFolder.root
    }

    @Test
    fun testInitializeCatalogWhenEmpty() = runBlocking {
        assertEquals(0, fakeMovieDao.getMovieCount())

        repository.initializeCatalogIfNeeded()

        assertEquals(2, fakeMovieDao.getMovieCount())
        val stream = repository.getCatalogStream().first()
        assertEquals(2, stream.size)
        assertEquals("The Conjuring", stream[0].title)
    }

    @Test
    fun testInitializeCatalogDoesNotOverwriteWhenNotEmpty() = runBlocking {
        fakeMovieDao.insertMovies(
            listOf(
                MovieEntity(
                    tmdbId = 999,
                    title = "Existing Movie",
                    releaseYear = 2020,
                    runtimeMinutes = 90,
                    scareCount = 1
                )
            )
        )

        repository.initializeCatalogIfNeeded()

        assertEquals(1, fakeMovieDao.getMovieCount())
        assertEquals(0, repository.getMovieCount())
        assertEquals("Existing Movie", fakeMovieDao.getMovieById(999)?.title)
    }

    @Test
    fun testNonAcousticMoviesExcludedFromCatalogSearchAndCount() = runBlocking {
        val manualOnly = MovieCatalogItem(
            tmdbId = 555001,
            title = "Manual Conjuring",
            releaseYear = 2020,
            runtimeMinutes = 95,
            scareCount = 7,
            hasAcousticSync = false
        )
        fakeMovieDao.insertMovies((testCatalog + manualOnly).map { MovieEntity.fromDomain(it) })

        // Total DB rows includes non-acoustic movie for future delta updates
        assertEquals(3, fakeMovieDao.getMovieCount())
        // Exposed repository count, catalog stream, and search return acoustic-sync movies only
        assertEquals(2, repository.getMovieCount())
        assertEquals(2, repository.getCatalogStream().first().size)
        assertEquals(1, repository.searchCatalog("conjuring").first().size)
        assertEquals("The Conjuring", repository.searchCatalog("conjuring").first()[0].title)
    }

    @Test
    fun testInitializeCatalogHealsExistingCorruptedMetadataWhilePreservingLastSynced() = runBlocking {
        val syncedAt = 1712345678000L
        fakeMovieDao.insertMovies(
            listOf(
                MovieEntity(
                    tmdbId = 138843,
                    title = "Old Mangled Title",
                    releaseYear = 2082,
                    runtimeMinutes = 100,
                    scareCount = 1,
                    posterPath = "/old.jpg",
                    hasAcousticSync = false,
                    syncType = "audio_hash",
                    lastSyncedAt = syncedAt,
                    tags = "NEW"
                )
            )
        )

        repository.initializeCatalogIfNeeded()

        val healed = fakeMovieDao.getMovieById(138843)
        assertNotNull(healed)
        assertEquals("The Conjuring", healed?.title)
        assertEquals(2013, healed?.releaseYear)
        assertEquals(112, healed?.runtimeMinutes)
        assertEquals(12, healed?.scareCount)
        assertEquals("/conjuring.jpg", healed?.posterPath)
        assertEquals(syncedAt, healed?.lastSyncedAt)
        assertEquals("", healed?.tags)
    }

    @Test
    fun testReplaceCatalogPreservingSyncRemovesStaleAndKeepsSyncedAt() = runBlocking {
        val syncedAt = 1712345678000L
        fakeMovieDao.insertMovies(
            listOf(
                MovieEntity(
                    tmdbId = 138843,
                    title = "Old Conjuring",
                    releaseYear = 2013,
                    runtimeMinutes = 112,
                    scareCount = 12,
                    lastSyncedAt = syncedAt
                ),
                MovieEntity(
                    tmdbId = 999999,
                    title = "Removed Legacy Movie",
                    releaseYear = 2004,
                    runtimeMinutes = 90,
                    scareCount = 2
                )
            )
        )

        fakeMovieDao.replaceCatalogPreservingSync(testCatalog.map { MovieEntity.fromDomain(it) })

        assertEquals(2, fakeMovieDao.getMovieCount())
        assertEquals(null, fakeMovieDao.getMovieById(999999))
        val conjuring = fakeMovieDao.getMovieById(138843)
        assertEquals("The Conjuring", conjuring?.title)
        assertEquals(syncedAt, conjuring?.lastSyncedAt)
    }

    @Test
    fun testGetMovieDetailsFetchesCdnWhenBundledAssetStale() = runBlocking {
        // DB expects "The Babadook" with 23 scares, while stale bundled asset has old title/scare count
        fakeMovieDao.insertMovies(
            listOf(
                MovieEntity(
                    tmdbId = 138843,
                    title = "The Conjuring",
                    releaseYear = 2013,
                    runtimeMinutes = 112,
                    scareCount = 2,
                    syncType = "audio_hash"
                )
            )
        )
        val freshRemote = testConjuringDetails.copy(
            scares = listOf(
                JumpScare("scare_01", 1000L, "major", "S1"),
                JumpScare("scare_02", 2000L, "minor", "S2")
            )
        )
        fakeCdnClient.movieDetailsMap[138843] = freshRemote

        val result = repository.getMovieDetails(138843)
        assertTrue(result.isSuccess)
        assertEquals(2, result.getOrNull()?.scares?.size)
    }

    @Test
    fun testGetMovieDetailsRefetchesCdnWhenAudioOffsetChanges() = runBlocking {
        fakeMovieDao.insertMovies(
            listOf(
                MovieEntity(
                    tmdbId = 138843,
                    title = "The Conjuring",
                    releaseYear = 2013,
                    runtimeMinutes = 112,
                    scareCount = 1,
                    syncType = "audio_hash",
                    audioOffsetMs = 18_500L
                )
            )
        )
        fakeCdnClient.movieDetailsMap[138843] = testConjuringDetails.copy(audioOffsetMs = 18_500L)

        val result = repository.getMovieDetails(138843)
        assertTrue(result.isSuccess)
        assertEquals(18_500L, result.getOrNull()?.audioOffsetMs)
    }

    @Test
    fun testSearchCatalog() = runBlocking {
        fakeMovieDao.insertMovies(testCatalog.map { MovieEntity.fromDomain(it) })

        val all = repository.searchCatalog("").first()
        assertEquals(2, all.size)

        val searched = repository.searchCatalog("conjuring").first()
        assertEquals(1, searched.size)
        assertEquals("The Conjuring", searched[0].title)

        val none = repository.searchCatalog("NonExistent").first()
        assertEquals(0, none.size)
    }

    @Test
    fun testGetMovieDetailsFromAssetLoader() = runBlocking {
        val result = repository.getMovieDetails(138843)
        assertTrue(result.isSuccess)
        val details = result.getOrNull()
        assertNotNull(details)
        assertEquals(138843, details?.tmdbId)
        assertEquals(1, details?.scares?.size)
    }

    @Test
    fun testGetMovieSyncDataFromAssetLoader() = runBlocking {
        val result = repository.getMovieSyncData(138843)
        assertTrue(result.isSuccess)
        val syncData = result.getOrNull()
        assertNotNull(syncData)
        assertEquals(138843, syncData?.tmdbId)
        assertEquals("audio_hash", syncData?.type)
        assertEquals(1, syncData?.audioHashes?.size)
    }

    @Test
    fun testGetMovieDetailsFromDiskCache() = runBlocking {
        val moviesDir = File(tempFolder.root, "movies").apply { mkdirs() }
        val cachedDetails = MovieDetails(
            tmdbId = 777,
            title = "Cached Movie",
            releaseYear = 2024,
            runtimeMinutes = 100,
            scares = emptyList()
        )
        File(moviesDir, "777.json").writeText(json.encodeToString(MovieDetails.serializer(), cachedDetails))

        val result = repository.getMovieDetails(777)
        assertTrue(result.isSuccess)
        assertEquals("Cached Movie", result.getOrNull()?.title)
    }

    @Test
    fun testGetMovieSyncDataFromDiskCache() = runBlocking {
        val syncDir = File(tempFolder.root, "sync").apply { mkdirs() }
        val cachedSync = MovieSyncData(
            tmdbId = 777,
            type = "audio_hash",
            fpVersion = dev.spookcue.audio.AcousticFingerprinter.CURRENT_FP_VERSION,
            audioHashes = emptyList()
        )
        File(syncDir, "777.json").writeText(json.encodeToString(MovieSyncData.serializer(), cachedSync))

        val result = repository.getMovieSyncData(777)
        assertTrue(result.isSuccess)
        assertEquals("audio_hash", result.getOrNull()?.type)
    }

    @Test
    fun testGetMovieSyncDataRejectsStaleV1DiskCacheAndRefetches() = runBlocking {
        val syncDir = File(tempFolder.root, "sync").apply { mkdirs() }
        val staleV1 = MovieSyncData(
            tmdbId = 778,
            type = "audio_hash",
            fpVersion = 1,
            audioHashes = listOf(dev.spookcue.data.model.AudioHashEntry(h = 1, t = 1000L))
        )
        File(syncDir, "778.json").writeText(json.encodeToString(MovieSyncData.serializer(), staleV1))

        val freshV2 = MovieSyncData(
            tmdbId = 778,
            type = "audio_hash",
            fpVersion = dev.spookcue.audio.AcousticFingerprinter.CURRENT_FP_VERSION,
            audioHashes = listOf(dev.spookcue.data.model.AudioHashEntry(h = 2, t = 2000L))
        )
        fakeCdnClient.movieSyncMap[778] = freshV2

        val result = repository.getMovieSyncData(778)
        assertTrue(result.isSuccess)
        assertEquals(2, result.getOrNull()?.fpVersion)
        assertEquals(2, result.getOrNull()?.audioHashes?.first()?.h)
    }

    @Test
    fun testGetMovieDetailsFallbackToCdnAndSavesToDisk() = runBlocking {
        val remoteDetails = MovieDetails(
            tmdbId = 888,
            title = "Remote Movie",
            releaseYear = 2025,
            runtimeMinutes = 95,
            scares = emptyList()
        )
        fakeCdnClient.movieDetailsMap[888] = remoteDetails

        val result = repository.getMovieDetails(888)
        assertTrue(result.isSuccess)
        assertEquals("Remote Movie", result.getOrNull()?.title)

        val diskFile = File(tempFolder.root, "movies/888.json")
        assertTrue(diskFile.exists())
        val decoded = json.decodeFromString<MovieDetails>(diskFile.readText())
        assertEquals(888, decoded.tmdbId)
    }

    @Test
    fun testRecordMovieSynced() = runBlocking {
        fakeMovieDao.insertMovies(testCatalog.map { MovieEntity.fromDomain(it) })

        val syncTime = 1700000000000L
        repository.recordMovieSynced(138843, syncTime)

        val updated = fakeMovieDao.getMovieById(138843)
        assertEquals(syncTime, updated?.lastSyncedAt)
    }

    @Test
    fun testStaleCalibrationSignatureInvalidatesDiskCacheAndFetchesSegments() = runBlocking {
        val moviesDir = File(tempFolder.root, "movies").apply { mkdirs() }
        val staleLocal = testConjuringDetails.copy(
            audioOffsetMs = -4500L,
            audioTimeScale = 1.0,
            audioSyncSig = "old_sig"
        )
        File(moviesDir, "138843.json").writeText(json.encodeToString(MovieDetails.serializer(), staleLocal))

        fakeMovieDao.insertMovies(
            listOf(
                MovieEntity.fromDomain(
                    testCatalog[0].copy(
                        audioOffsetMs = -4500L,
                        audioTimeScale = 0.95904,
                        audioSyncSig = "new_sig"
                    )
                )
            )
        )
        val refreshedRemote = staleLocal.copy(
            audioTimeScale = 0.95904,
            audioSyncSig = "new_sig",
            audioSyncSegments = listOf(
                dev.spookcue.data.model.AudioSyncSegment(startHashMs = 0L, offsetMs = -4500L),
                dev.spookcue.data.model.AudioSyncSegment(startHashMs = 1800_000L, offsetMs = -9000L)
            )
        )
        fakeCdnClient.movieDetailsMap[138843] = refreshedRemote

        val result = repository.getMovieDetails(138843)
        assertTrue(result.isSuccess)
        val loaded = result.getOrNull()!!
        assertEquals("new_sig", loaded.audioSyncSig)
        assertEquals(0.95904, loaded.audioTimeScale, 1e-5)
        assertEquals(2, loaded.audioSyncSegments.size)
    }

    private class FakeMovieDao : MovieDao {
        private val moviesFlow = MutableStateFlow<List<MovieEntity>>(emptyList())

        override fun getAllMovies(): Flow<List<MovieEntity>> =
            moviesFlow.map { list -> list.filter { it.hasAcousticSync } }

        override fun searchMoviesFts(matchQuery: String): Flow<List<MovieEntity>> {
            val term = matchQuery.replace("*", "").lowercase()
            return moviesFlow.map { list ->
                list.filter { it.hasAcousticSync && it.title.lowercase().contains(term) }
            }
        }

        override fun searchMoviesLike(query: String): Flow<List<MovieEntity>> {
            val term = query.lowercase()
            return moviesFlow.map { list ->
                list.filter { it.hasAcousticSync && it.title.lowercase().contains(term) }
            }
        }

        override suspend fun getMovieById(tmdbId: Int): MovieEntity? {
            return moviesFlow.value.find { it.tmdbId == tmdbId }
        }

        override suspend fun getMovieCount(): Int = moviesFlow.value.size

        override suspend fun getAcousticMovieCount(): Int = moviesFlow.value.count { it.hasAcousticSync }

        override suspend fun getAllMovieIds(): List<Int> = moviesFlow.value.map { it.tmdbId }

        override suspend fun getSyncedTimestamps(): List<SyncedMovieTimestamp> {
            return moviesFlow.value.mapNotNull { m ->
                m.lastSyncedAt?.let { SyncedMovieTimestamp(m.tmdbId, it) }
            }
        }

        override suspend fun insertMovies(movies: List<MovieEntity>) {
            val current = moviesFlow.value.toMutableList()
            for (movie in movies) {
                current.removeAll { it.tmdbId == movie.tmdbId }
                current.add(movie)
            }
            moviesFlow.value = current
        }

        override suspend fun deleteMoviesByIds(tmdbIds: List<Int>) {
            val idSet = tmdbIds.toSet()
            moviesFlow.value = moviesFlow.value.filterNot { it.tmdbId in idSet }
        }

        override suspend fun updateLastSynced(tmdbId: Int, timestamp: Long) {
            val current = moviesFlow.value.toMutableList()
            val index = current.indexOfFirst { it.tmdbId == tmdbId }
            if (index != -1) {
                current[index] = current[index].copy(lastSyncedAt = timestamp)
                moviesFlow.value = current
            }
        }

        override suspend fun updatePosterPath(tmdbId: Int, posterPath: String) {
            val current = moviesFlow.value.toMutableList()
            val index = current.indexOfFirst { it.tmdbId == tmdbId }
            if (index != -1) {
                current[index] = current[index].copy(posterPath = posterPath)
                moviesFlow.value = current
            }
        }

        override suspend fun updateSyncType(tmdbId: Int, syncType: String) {
            val current = moviesFlow.value.toMutableList()
            val index = current.indexOfFirst { it.tmdbId == tmdbId }
            if (index != -1) {
                current[index] = current[index].copy(syncType = syncType)
                moviesFlow.value = current
            }
        }

        override suspend fun updateHasAcousticSync(tmdbId: Int, hasAcousticSync: Boolean) {
            val current = moviesFlow.value.toMutableList()
            val index = current.indexOfFirst { it.tmdbId == tmdbId }
            if (index != -1) {
                current[index] = current[index].copy(hasAcousticSync = hasAcousticSync)
                moviesFlow.value = current
            }
        }

        override suspend fun updateCatalogMetadata(
            tmdbId: Int,
            title: String,
            releaseYear: Int,
            runtimeMinutes: Int,
            scareCount: Int,
            posterPath: String?,
            hasAcousticSync: Boolean,
            syncType: String,
            audioOffsetMs: Long,
            audioTimeScale: Double,
            audioSyncSig: String,
            tags: String
        ) {
            val current = moviesFlow.value.toMutableList()
            val index = current.indexOfFirst { it.tmdbId == tmdbId }
            if (index != -1) {
                val prev = current[index]
                current[index] = prev.copy(
                    title = title,
                    releaseYear = releaseYear,
                    runtimeMinutes = runtimeMinutes,
                    scareCount = scareCount,
                    posterPath = posterPath ?: prev.posterPath,
                    hasAcousticSync = hasAcousticSync,
                    syncType = syncType,
                    audioOffsetMs = audioOffsetMs,
                    audioTimeScale = audioTimeScale,
                    audioSyncSig = audioSyncSig,
                    tags = tags
                )
                moviesFlow.value = current
            }
        }

        override suspend fun deleteAllMovies() {
            moviesFlow.value = emptyList()
        }
    }

    private class FakeAssetLoader(
        private val catalog: List<MovieCatalogItem>,
        private val detailsMap: Map<Int, MovieDetails>,
        private val syncMap: Map<Int, MovieSyncData> = emptyMap()
    ) : AssetLoader {
        override fun loadCatalog(): List<MovieCatalogItem> = catalog
        override fun loadMovieDetails(tmdbId: Int): MovieDetails? = detailsMap[tmdbId]
        override fun loadMovieSyncData(tmdbId: Int): MovieSyncData? = syncMap[tmdbId]
        override fun getBundledSyncTmdbIds(): Set<Int> = syncMap.keys
    }

    private class FakeCdnClient : CdnClient {
        val movieDetailsMap = mutableMapOf<Int, MovieDetails>()
        val movieSyncMap = mutableMapOf<Int, MovieSyncData>()

        override suspend fun fetchVersion(): Result<VersionInfo> = Result.success(VersionInfo(1L))
        override suspend fun fetchCatalog(): Result<List<MovieCatalogItem>> = Result.success(emptyList())
        override suspend fun fetchMovieDetails(tmdbId: Int): Result<MovieDetails> {
            val details = movieDetailsMap[tmdbId]
            return if (details != null) {
                Result.success(details)
            } else {
                Result.failure(Exception("Movie not found on CDN"))
            }
        }

        override suspend fun fetchMovieSyncData(tmdbId: Int): Result<MovieSyncData> {
            val syncData = movieSyncMap[tmdbId]
            return if (syncData != null) {
                Result.success(syncData)
            } else {
                Result.failure(Exception("Sync data not found on CDN"))
            }
        }
    }
}
