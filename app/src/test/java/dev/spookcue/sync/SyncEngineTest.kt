package dev.spookcue.sync

import dev.spookcue.audio.AcousticFingerprinter
import dev.spookcue.audio.AudioEnergyMeter
import dev.spookcue.data.model.AudioHashEntry
import dev.spookcue.data.model.JumpScare
import dev.spookcue.data.model.MovieDetails
import dev.spookcue.data.model.MovieSyncData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

class SyncEngineTest {

    private lateinit var syncEngine: SyncEngine
    private lateinit var movieClock: MovieClock
    private lateinit var audioHashMatcher: AudioHashMatcher
    private lateinit var acousticFingerprinter: AcousticFingerprinter
    private lateinit var audioEnergyMeter: AudioEnergyMeter
    private var simulatedTime: Long = 0L

    private val sampleMovie = MovieDetails(
        tmdbId = 202,
        title = "A Quiet Place",
        releaseYear = 2018,
        runtimeMinutes = 90,
        syncType = "audio_hash",
        scares = listOf(
            JumpScare(
                id = "scare1",
                resolvedTimeMs = 600_000L,
                type = "major",
                description = "Monster attacks the silo"
            )
        )
    )

    private val sampleHashSyncData by lazy {
        MovieSyncData(
            tmdbId = 202,
            type = "audio_hash",
            audioHashes = listOf(
                AudioHashEntry(h = 1001, t = 20_000L),
                AudioHashEntry(h = 1002, t = 20_500L),
                AudioHashEntry(h = 1003, t = 21_000L),
                AudioHashEntry(h = 1004, t = 21_500L),
                AudioHashEntry(h = 1005, t = 22_000L),
                AudioHashEntry(h = 1006, t = 22_500L),
                AudioHashEntry(h = 1007, t = 23_000L),
                AudioHashEntry(h = 1008, t = 23_500L),
                AudioHashEntry(h = 1009, t = 24_000L),
                AudioHashEntry(h = 1010, t = 24_500L),
                AudioHashEntry(h = 1011, t = 25_000L),
                AudioHashEntry(h = 1012, t = 25_500L),
                AudioHashEntry(h = 1013, t = 26_000L),
                AudioHashEntry(h = 1014, t = 26_500L)
            )
        )
    }

    @Before
    fun setUp() {
        movieClock = MovieClock()
        audioHashMatcher = AudioHashMatcher()
        acousticFingerprinter = AcousticFingerprinter()
        audioEnergyMeter = AudioEnergyMeter()

        simulatedTime = 10_000L
        movieClock.timeProvider = { simulatedTime }

        syncEngine = SyncEngine(
            movieClock = movieClock,
            audioHashMatcher = audioHashMatcher,
            acousticFingerprinter = acousticFingerprinter,
            audioEnergyMeter = audioEnergyMeter
        )
        syncEngine.timeProvider = { simulatedTime }
    }

    @Test
    fun testAcousticHashMatchStage1FastLock() {
        syncEngine.start(sampleMovie, sampleHashSyncData)
        assertTrue(syncEngine.state.value is SyncState.FindingProgress)

        // 12 matching sample hashes captured at system time 5000L (fast-lock requires >= 12 with 0 runner-up)
        // Offsets match 20_000L - 0L = 20_000L
        val sampleHashes = listOf(
            AudioHashEntry(h = 1001, t = 0L),
            AudioHashEntry(h = 1002, t = 500L),
            AudioHashEntry(h = 1003, t = 1000L),
            AudioHashEntry(h = 1004, t = 1500L),
            AudioHashEntry(h = 1005, t = 2000L),
            AudioHashEntry(h = 1006, t = 2500L),
            AudioHashEntry(h = 1007, t = 3000L),
            AudioHashEntry(h = 1008, t = 3500L),
            AudioHashEntry(h = 1009, t = 4000L),
            AudioHashEntry(h = 1010, t = 4500L),
            AudioHashEntry(h = 1011, t = 5000L),
            AudioHashEntry(h = 1012, t = 5500L)
        )

        simulatedTime = 5000L
        syncEngine.onAudioHashesExtracted(sampleHashes, bufferDurationMs = 3000L)

        val state = syncEngine.state.value
        assertTrue("Expected MoviePlaying after clean hash lock but was $state", state is SyncState.MoviePlaying)
        val playing = state as SyncState.MoviePlaying
        assertEquals(23_000L, playing.currentMovieTimeMs)
    }

    @Test
    fun testAcousticTemporalConsensusVerification() {
        // Reference data with primary sequence at 20s and runner-up sequence at 50s
        val syncData = MovieSyncData(
            tmdbId = 202,
            type = "audio_hash",
            audioHashes = listOf(
                AudioHashEntry(h = 2001, t = 20_000L),
                AudioHashEntry(h = 2002, t = 20_500L),
                AudioHashEntry(h = 2003, t = 21_000L),
                AudioHashEntry(h = 2004, t = 21_500L),
                AudioHashEntry(h = 2005, t = 22_000L),
                AudioHashEntry(h = 2006, t = 22_500L),
                AudioHashEntry(h = 2007, t = 23_000L),
                AudioHashEntry(h = 2008, t = 23_500L),
                AudioHashEntry(h = 2009, t = 24_000L),
                AudioHashEntry(h = 2010, t = 24_500L),
                AudioHashEntry(h = 2011, t = 25_000L),
                AudioHashEntry(h = 2012, t = 25_500L),
                // Secondary runner-up bucket (exactly 2 aligned matches at offset 50000)
                AudioHashEntry(h = 2001, t = 50_000L),
                AudioHashEntry(h = 2002, t = 50_500L)
            )
        )
        syncEngine.start(sampleMovie, syncData)
        assertTrue(syncEngine.state.value is SyncState.FindingProgress)

        // Window 1 at system time 1000L — 10 primary matches, 2 runner-up (weighted ratio >= 3.5, votes = 10)
        val window1 = listOf(
            AudioHashEntry(h = 2001, t = 0L),
            AudioHashEntry(h = 2002, t = 500L),
            AudioHashEntry(h = 2003, t = 1000L),
            AudioHashEntry(h = 2004, t = 1500L),
            AudioHashEntry(h = 2005, t = 2000L),
            AudioHashEntry(h = 2006, t = 2500L),
            AudioHashEntry(h = 2007, t = 3000L),
            AudioHashEntry(h = 2008, t = 3500L),
            AudioHashEntry(h = 2009, t = 4000L),
            AudioHashEntry(h = 2010, t = 4500L)
        )

        simulatedTime = 1000L
        syncEngine.onAudioHashesExtracted(window1, bufferDurationMs = 2500L)

        // Candidate 1 registered — should still be in FindingProgress awaiting confirmation
        val stateAfterWindow1 = syncEngine.state.value
        assertTrue("Expected FindingProgress pending consensus confirmation but was $stateAfterWindow1", stateAfterWindow1 is SyncState.FindingProgress)

        // Window 2 only 500ms later — must NOT lock yet (overlapping hop < 2000ms span)
        val windowOverlap = listOf(
            AudioHashEntry(h = 2002, t = 0L),
            AudioHashEntry(h = 2003, t = 500L),
            AudioHashEntry(h = 2004, t = 1000L),
            AudioHashEntry(h = 2005, t = 1500L),
            AudioHashEntry(h = 2006, t = 2000L),
            AudioHashEntry(h = 2007, t = 2500L),
            AudioHashEntry(h = 2008, t = 3000L),
            AudioHashEntry(h = 2009, t = 3500L),
            AudioHashEntry(h = 2010, t = 4000L),
            AudioHashEntry(h = 2011, t = 4500L)
        )
        simulatedTime = 1500L
        syncEngine.onAudioHashesExtracted(windowOverlap, bufferDurationMs = 2500L)
        assertTrue("Should NOT lock on overlapping 500ms hop before >= 2000ms span",
            syncEngine.state.value is SyncState.FindingProgress)

        // Window 3 at system time 3000L (+2000ms span from first hit), movie advanced by +2000ms
        val windowSpanMet = listOf(
            AudioHashEntry(h = 2001, t = 0L),
            AudioHashEntry(h = 2002, t = 500L),
            AudioHashEntry(h = 2003, t = 1000L),
            AudioHashEntry(h = 2004, t = 1500L),
            AudioHashEntry(h = 2005, t = 2000L),
            AudioHashEntry(h = 2006, t = 2500L),
            AudioHashEntry(h = 2007, t = 3000L),
            AudioHashEntry(h = 2008, t = 3500L),
            AudioHashEntry(h = 2009, t = 4000L),
            AudioHashEntry(h = 2010, t = 4500L)
        ).map { AudioHashEntry(h = it.h, t = it.t - 2000L) }

        simulatedTime = 3000L
        syncEngine.onAudioHashesExtracted(windowSpanMet, bufferDurationMs = 2500L)

        // Consensus confirmed once real span >= 2000ms (ratio >= 3.5 && votes >= 10)
        val stateAfterSpan = syncEngine.state.value
        assertTrue("Expected MoviePlaying after >= 2000ms consensus span but was $stateAfterSpan", stateAfterSpan is SyncState.MoviePlaying)
    }

    @Test
    fun testMultiHypothesisTrackerSurvivesSpuriousCandidate() {
        val syncData = MovieSyncData(
            tmdbId = 202,
            type = "audio_hash",
            audioHashes = (0..11).map { i -> AudioHashEntry(h = 3100 + i, t = 20_000L + i * 500L) } +
                listOf(AudioHashEntry(h = 3100, t = 90_000L), AudioHashEntry(h = 3101, t = 90_500L)) +
                (0..11).map { i -> AudioHashEntry(h = 4100 + i, t = 300_000L + i * 500L) } +
                listOf(AudioHashEntry(h = 4100, t = 400_000L), AudioHashEntry(h = 4101, t = 400_500L))
        )
        syncEngine.start(sampleMovie, syncData)

        // Real candidate at t=1000ms (20s offset)
        val realW1 = (0..9).map { i -> AudioHashEntry(h = 3100 + i, t = i * 500L) }
        simulatedTime = 1000L
        syncEngine.onAudioHashesExtracted(realW1, bufferDurationMs = 2500L)
        assertTrue(syncEngine.state.value is SyncState.FindingProgress)

        // Spurious unrelated candidate arrives at t=2000ms (300s offset) — must NOT clobber real track!
        val spuriousW = (0..9).map { i -> AudioHashEntry(h = 4100 + i, t = i * 500L) }
        simulatedTime = 2000L
        syncEngine.onAudioHashesExtracted(spuriousW, bufferDurationMs = 2500L)
        assertTrue(syncEngine.state.value is SyncState.FindingProgress)

        // Real candidate returns at t=3000ms (+2000ms from first hit) and confirms lock at ~24.5s!
        val realW2 = (0..9).map { i -> AudioHashEntry(h = 3100 + i, t = i * 500L - 2000L) }
        simulatedTime = 3000L
        syncEngine.onAudioHashesExtracted(realW2, bufferDurationMs = 2500L)
        assertTrue("Multi-hypothesis tracker should preserve real track across spurious hit",
            syncEngine.state.value is SyncState.MoviePlaying)
        val playing = syncEngine.state.value as SyncState.MoviePlaying
        assertTrue("Expected lock near 24.5s but was ${playing.currentMovieTimeMs}ms",
            playing.currentMovieTimeMs in 23_000L..26_000L)
    }

    @Test
    fun testAcousticHashBoundedDriftCorrection() {
        syncEngine.start(sampleMovie, sampleHashSyncData)

        // Lock at 20s with 12 clean hashes (fast-lock)
        val sampleHashes = listOf(
            AudioHashEntry(h = 1001, t = 0L),
            AudioHashEntry(h = 1002, t = 500L),
            AudioHashEntry(h = 1003, t = 1000L),
            AudioHashEntry(h = 1004, t = 1500L),
            AudioHashEntry(h = 1005, t = 2000L),
            AudioHashEntry(h = 1006, t = 2500L),
            AudioHashEntry(h = 1007, t = 3000L),
            AudioHashEntry(h = 1008, t = 3500L),
            AudioHashEntry(h = 1009, t = 4000L),
            AudioHashEntry(h = 1010, t = 4500L),
            AudioHashEntry(h = 1011, t = 5000L),
            AudioHashEntry(h = 1012, t = 5500L)
        )
        simulatedTime = 5000L
        syncEngine.onAudioHashesExtracted(sampleHashes, bufferDurationMs = 3000L)
        assertTrue(syncEngine.state.value is SyncState.MoviePlaying)

        // Advance system time by 7s (past the 5s drift cooldown) -> clock is at 30_000L
        simulatedTime = 12_000L
        assertEquals(30_000L, movieClock.getCurrentMovieTimeMs())

        // Live audio arrives corresponding to 20_000L offset + 3000ms = 23_000L (drift is -7000ms)
        // Drift exceeds DRIFT_CORRECTION_MAX_MS (6000ms), so no correction should be applied
        val driftHashes = listOf(
            AudioHashEntry(h = 1001, t = 0L),
            AudioHashEntry(h = 1002, t = 500L),
            AudioHashEntry(h = 1003, t = 1000L),
            AudioHashEntry(h = 1004, t = 1500L),
            AudioHashEntry(h = 1005, t = 2000L),
            AudioHashEntry(h = 1006, t = 2500L),
            AudioHashEntry(h = 1007, t = 3000L),
            AudioHashEntry(h = 1008, t = 3500L),
            AudioHashEntry(h = 1009, t = 4000L),
            AudioHashEntry(h = 1010, t = 4500L),
            AudioHashEntry(h = 1011, t = 5000L),
            AudioHashEntry(h = 1012, t = 5500L)
        )
        syncEngine.onAudioHashesExtracted(driftHashes, bufferDurationMs = 3000L)
        assertEquals(30_000L, movieClock.getCurrentMovieTimeMs())

        // Now test a correctable drift: advance 1s more, provide hashes matching 28_000ms
        // clock is at 31_000ms, bounded match returns 28_000ms -> drift = -3000ms
        // DRIFT_DAMPING_FACTOR = 0.15 -> correction = -450ms -> clock becomes 30_550ms
        simulatedTime = 18_000L  // past cooldown from last call
        assertEquals(36_000L, movieClock.getCurrentMovieTimeMs())

        // Hashes that land at offset 25_000ms + 3000ms bufferDuration = 28_000ms
        // We use hashes starting at h=1011 (t=25_000L in index) with sample t starting at 0
        val correctionHashes = listOf(
            AudioHashEntry(h = 1011, t = 0L),
            AudioHashEntry(h = 1012, t = 500L),
            AudioHashEntry(h = 1013, t = 1000L),
            AudioHashEntry(h = 1014, t = 1500L),
            AudioHashEntry(h = 1001, t = 5000L)   // Also matches at 20_000L but outside bounded window
        )
        syncEngine.onAudioHashesExtracted(correctionHashes, bufferDurationMs = 3000L)
        // Bounded match finds offset ~25_000 + 3000 = 28_000ms, drift = 28_000 - 36_000 = -8000ms
        // -8000ms exceeds DRIFT_CORRECTION_MAX_MS (2500ms) so no correction
        assertEquals(36_000L, movieClock.getCurrentMovieTimeMs())
    }

    @Test
    fun testDriftCorrectionRejectsLargeOffsetAndWeakMatchesAndAppliesStrongTightDrift() {
        // 24 unique hashes spread over 10s so we can test 10-vote strong vs 5-vote weak vs 4s offset drift
        val richSyncData = MovieSyncData(
            tmdbId = 202,
            type = "audio_hash",
            audioHashes = (0 until 24).map { i -> AudioHashEntry(h = 8001 + i, t = 20_000L + i * 500L) }
        )
        syncEngine.start(sampleMovie, richSyncData)

        // Fast-lock at 20_000 + 3_000 = 23_000ms (simulatedTime = 5_000ms)
        val lockHashes = (0 until 12).map { i -> AudioHashEntry(h = 8001 + i, t = i * 500L) }
        simulatedTime = 5_000L
        syncEngine.onAudioHashesExtracted(lockHashes, bufferDurationMs = 3000L)
        assertEquals(23_000L, movieClock.getCurrentMovieTimeMs())

        // 1. Advance 6s -> clock at 29_000ms; match at 25_000ms (drift = -4000ms > 2500ms max) -> must NOT steer clock
        simulatedTime = 11_000L
        val largeDriftHashes = (4 until 16).map { i -> AudioHashEntry(h = 8001 + i, t = (i - 4) * 500L) } // offset 22_000 + 3_000 = 25_000
        syncEngine.onAudioHashesExtracted(largeDriftHashes, bufferDurationMs = 3000L)
        assertEquals(29_000L, movieClock.getCurrentMovieTimeMs())

        // 2. Weak 5-vote match at 27_500ms (drift = -1500ms, within max, but votes=5 < DRIFT_MIN_VOTES=10) -> must NOT steer clock
        val weakTightHashes = (9 until 14).map { i -> AudioHashEntry(h = 8001 + i, t = (i - 9) * 500L) } // offset 24_500 + 3_000 = 27_500
        syncEngine.onAudioHashesExtracted(weakTightHashes, bufferDurationMs = 3000L)
        assertEquals(29_000L, movieClock.getCurrentMovieTimeMs())

        // 3. Strong 12-vote match at 27_500ms (drift = -1500ms, votes=12 >= 10, ratio >> 2.0) -> applies 0.15 * -1500 = -225ms
        val strongTightHashes = (9 until 21).map { i -> AudioHashEntry(h = 8001 + i, t = (i - 9) * 500L) } // offset 24_500 + 3_000 = 27_500
        syncEngine.onAudioHashesExtracted(strongTightHashes, bufferDurationMs = 3000L)
        assertEquals(28_775L, movieClock.getCurrentMovieTimeMs())
    }

    @Test
    fun testManualPauseAndResumeToggle() {
        syncEngine.start(sampleMovie, sampleHashSyncData)
        syncEngine.simulateAcousticLock(30_000L)
        assertTrue(syncEngine.state.value is SyncState.MoviePlaying)

        // Toggle pause -> paused
        syncEngine.togglePause()
        assertTrue(syncEngine.state.value is SyncState.MoviePaused)
        assertTrue(movieClock.isFrozen)

        // Toggle pause -> playing
        syncEngine.togglePause()
        assertTrue(syncEngine.state.value is SyncState.MoviePlaying)
        assertTrue(movieClock.isRunning)
    }

    @Test
    fun testAcousticHashPausedResume() {
        syncEngine.start(sampleMovie, sampleHashSyncData)
        syncEngine.simulateAcousticLock(20_000L)
        assertTrue(syncEngine.state.value is SyncState.MoviePlaying)

        syncEngine.togglePause()
        assertTrue(syncEngine.state.value is SyncState.MoviePaused)

        // Provide 6 hashes near paused position (22_000L) — matchBounded requires minVotes = 5, minScore = 4.0f
        val resumeHashes = listOf(
            AudioHashEntry(h = 1005, t = 0L),
            AudioHashEntry(h = 1006, t = 500L),
            AudioHashEntry(h = 1007, t = 1000L),
            AudioHashEntry(h = 1008, t = 1500L),
            AudioHashEntry(h = 1009, t = 2000L),
            AudioHashEntry(h = 1010, t = 2500L)
        )

        simulatedTime = 60_000L
        syncEngine.onAudioHashesExtracted(resumeHashes, bufferDurationMs = 3000L)

        val state = syncEngine.state.value
        assertTrue("Expected MoviePlaying after resume but was $state", state is SyncState.MoviePlaying)
        assertEquals(25_000L, (state as SyncState.MoviePlaying).currentMovieTimeMs)
    }

    @Test
    fun testPostLockValidationForcesResyncOnConsecutiveMisses() {
        // Lock the engine to position 20_000ms via fast-lock
        syncEngine.start(sampleMovie, sampleHashSyncData)

        val lockHashes = (0..11).map { AudioHashEntry(h = 1001 + it, t = it * 500L) }
        simulatedTime = 5000L
        syncEngine.onAudioHashesExtracted(lockHashes, bufferDurationMs = 3000L)
        assertTrue("Should be MoviePlaying after lock", syncEngine.state.value is SyncState.MoviePlaying)

        val garbageHashes = listOf(
            AudioHashEntry(h = 999001, t = 0L),
            AudioHashEntry(h = 999002, t = 500L),
            AudioHashEntry(h = 999003, t = 1000L)
        )

        // 21 active misses within 30s window — still below threshold (22), stay MoviePlaying
        for (i in 1..21) {
            simulatedTime = 5000L + (i * 1200L)
            syncEngine.onAudioHashesExtracted(garbageHashes, bufferDurationMs = 3000L)
        }
        assertTrue("Should still be MoviePlaying after 21 misses", syncEngine.state.value is SyncState.MoviePlaying)

        // 22nd active miss within 30s window — crosses POST_LOCK_MISS_THRESHOLD (22) -> forceResync
        simulatedTime = 5000L + (22 * 1200L)
        syncEngine.onAudioHashesExtracted(garbageHashes, bufferDurationMs = 3000L)
        assertTrue("Should be FindingProgress after post-lock validation failure",
            syncEngine.state.value is SyncState.FindingProgress)
    }

    @Test
    fun testPostLockValidationNotTriggeredImmediatelyAfterWindowAndRecoversOnSustainedLoss() {
        syncEngine.start(sampleMovie, sampleHashSyncData)

        val lockHashes = (0..11).map { AudioHashEntry(h = 1001 + it, t = it * 500L) }
        simulatedTime = 5000L
        syncEngine.onAudioHashesExtracted(lockHashes, bufferDurationMs = 3000L)
        assertTrue("Should be MoviePlaying after lock", syncEngine.state.value is SyncState.MoviePlaying)

        // Jump past the 30s post-lock validation window
        val garbageHashes = listOf(
            AudioHashEntry(h = 999001, t = 0L),
            AudioHashEntry(h = 999002, t = 500L)
        )

        // 22 misses after 30s window — below SUSTAINED_LOSS_MISS_THRESHOLD (28), stay MoviePlaying
        for (i in 1..22) {
            simulatedTime = 40_000L + (i * 1000L)
            syncEngine.onAudioHashesExtracted(garbageHashes, bufferDurationMs = 3000L)
        }
        assertTrue("Should still be MoviePlaying below sustained loss threshold",
            syncEngine.state.value is SyncState.MoviePlaying)

        // Reach 28 consecutive active misses -> sustained sync loss triggers resync
        for (i in 23..28) {
            simulatedTime = 40_000L + (i * 1000L)
            syncEngine.onAudioHashesExtracted(garbageHashes, bufferDurationMs = 3000L)
        }
        assertTrue("Should resync after 28 consecutive active misses",
            syncEngine.state.value is SyncState.FindingProgress)
    }

    @Test
    fun testQuietAudioEnergySkipsMissCounting() {
        syncEngine.start(sampleMovie, sampleHashSyncData)
        val lockHashes = (0..11).map { AudioHashEntry(h = 1001 + it, t = it * 500L) }
        simulatedTime = 5000L
        syncEngine.onAudioHashesExtracted(lockHashes, bufferDurationMs = 3000L)
        assertTrue(syncEngine.state.value is SyncState.MoviePlaying)

        // Feed quiet room audio (~18-25 dB, below PAUSE_SILENCE_MAX_DB = 36f)
        val quietSamples = ShortArray(512) { 10 }
        repeat(10) { audioEnergyMeter.processFrame(quietSamples) }
        assertTrue(audioEnergyMeter.getInstantEnergyDb() > 0f && audioEnergyMeter.isEnergyDropped())

        val garbageHashes = listOf(AudioHashEntry(h = 999001, t = 0L))
        for (i in 1..10) {
            simulatedTime = 5000L + (i * 1000L)
            syncEngine.onAudioHashesExtracted(garbageHashes, bufferDurationMs = 3000L)
        }
        assertTrue("Quiet scenes must not count toward post-lock resync misses",
            syncEngine.state.value is SyncState.MoviePlaying)
    }

    @Test
    fun testAudioOffsetTranslatesFileTimestampsToCanonicalTime() {
        // Pre-movie logo hashes (t < audioOffsetMs) must be ignored, while movie hashes shift by -audioOffsetMs.
        val shiftedSyncData = MovieSyncData(
            tmdbId = 202,
            type = "audio_hash",
            audioHashes = listOf(
                AudioHashEntry(h = 9001, t = 5_000L), // Pre-movie intro before 15s offset
                AudioHashEntry(h = 9002, t = 5_500L),
                AudioHashEntry(h = 1001, t = 35_000L),
                AudioHashEntry(h = 1002, t = 35_500L),
                AudioHashEntry(h = 1003, t = 36_000L),
                AudioHashEntry(h = 1004, t = 36_500L),
                AudioHashEntry(h = 1005, t = 37_000L),
                AudioHashEntry(h = 1006, t = 37_500L),
                AudioHashEntry(h = 1007, t = 38_000L),
                AudioHashEntry(h = 1008, t = 38_500L),
                AudioHashEntry(h = 1009, t = 39_000L),
                AudioHashEntry(h = 1010, t = 39_500L),
                AudioHashEntry(h = 1011, t = 40_000L),
                AudioHashEntry(h = 1012, t = 40_500L)
            )
        )
        val movieWithPositiveOffset = sampleMovie.copy(audioOffsetMs = 15_000L)
        syncEngine.start(movieWithPositiveOffset, shiftedSyncData)

        val sampleHashes = (0..11).map { idx ->
            AudioHashEntry(h = 1001 + idx, t = idx * 500L)
        }
        simulatedTime = 5000L
        syncEngine.onAudioHashesExtracted(sampleHashes, bufferDurationMs = 3000L)

        val state = syncEngine.state.value
        assertTrue("Expected MoviePlaying after offset-adjusted lock but was $state", state is SyncState.MoviePlaying)
        val playing = state as SyncState.MoviePlaying
        assertEquals(23_000L, playing.currentMovieTimeMs)
        assertEquals(15_000L, syncEngine.debugInfo.value.audioOffsetMs)
    }

    @Test
    fun testNegativeAudioOffsetShiftsMatchedTimeForward() {
        val trimmedSyncData = MovieSyncData(
            tmdbId = 202,
            type = "audio_hash",
            audioHashes = (0..11).map { idx ->
                AudioHashEntry(h = 3001 + idx, t = 12_000L + idx * 500L)
            }
        )
        val movieWithNegativeOffset = sampleMovie.copy(audioOffsetMs = -8_000L)
        syncEngine.start(movieWithNegativeOffset, trimmedSyncData)

        val sampleHashes = (0..11).map { idx ->
            AudioHashEntry(h = 3001 + idx, t = idx * 500L)
        }
        simulatedTime = 5000L
        syncEngine.onAudioHashesExtracted(sampleHashes, bufferDurationMs = 3000L)

        val state = syncEngine.state.value
        assertTrue(state is SyncState.MoviePlaying)
        assertEquals(23_000L, (state as SyncState.MoviePlaying).currentMovieTimeMs)
    }

    @Test
    fun testAudioTimeScaleCompensatesSpeedupPlaybackHashes() {
        // 25fps PAL speedup: scale=0.95904 with +5s opening logo.
        // Hash at t_hash = round(0.95904 * canonicalT) + 5000 -> canonicalT = 300_000ms.
        val scale = 0.95904
        val logoOffsetMs = 5_000L
        val scaledHashes = (0..11).map { idx ->
            val canonicalT = 300_000L + idx * 500L
            val fileT = kotlin.math.round(scale * canonicalT).toLong() + logoOffsetMs
            AudioHashEntry(h = 4001 + idx, t = fileT)
        }
        val movieScaled = sampleMovie.copy(
            audioOffsetMs = logoOffsetMs,
            audioTimeScale = scale,
            audioSyncSig = "pal25fps"
        )
        syncEngine.start(movieScaled, MovieSyncData(tmdbId = 202, type = "audio_hash", audioHashes = scaledHashes))

        val sampleHashes = (0..11).map { idx ->
            AudioHashEntry(h = 4001 + idx, t = idx * 500L)
        }
        simulatedTime = 5000L
        syncEngine.onAudioHashesExtracted(sampleHashes, bufferDurationMs = 3000L)

        val state = syncEngine.state.value
        assertTrue("Expected MoviePlaying after scaled lock but was $state", state is SyncState.MoviePlaying)
        assertEquals(303_000L, (state as SyncState.MoviePlaying).currentMovieTimeMs)
        assertEquals(0.95904, syncEngine.debugInfo.value.audioTimeScale, 1e-5)
    }

    @Test
    fun testPiecewiseSyncSegmentsMapMidMovieCutsAndExcludeInsertedGap() {
        // Seg 0 [0..500_000): offset -4500ms
        // Inserted cut gap [495_000..520_000) excluded by endHashMs on Seg 0
        // Seg 1 [520_000..end): offset -9000ms
        val segments = listOf(
            dev.spookcue.data.model.AudioSyncSegment(
                startHashMs = 0L,
                endHashMs = 495_000L,
                offsetMs = -4_500L
            ),
            dev.spookcue.data.model.AudioSyncSegment(
                startHashMs = 520_000L,
                offsetMs = -9_000L
            )
        )
        val segHashes = mutableListOf<AudioHashEntry>()
        // Early segment hashes (hash 100_000 -> canonical 104_500)
        for (idx in 0..11) {
            segHashes.add(AudioHashEntry(h = 5001 + idx, t = 100_000L + idx * 500L))
        }
        // Excluded inserted-scene hashes [495_000..520_000) -> must be ignored
        for (idx in 0..11) {
            segHashes.add(AudioHashEntry(h = 6001 + idx, t = 500_000L + idx * 500L))
        }
        // Late segment hashes (hash 600_000 -> canonical 609_000)
        for (idx in 0..11) {
            segHashes.add(AudioHashEntry(h = 7001 + idx, t = 600_000L + idx * 500L))
        }

        val moviePiecewise = sampleMovie.copy(
            audioOffsetMs = -4_500L,
            audioSyncSegments = segments,
            audioSyncSig = "seg2test"
        )
        syncEngine.start(moviePiecewise, MovieSyncData(tmdbId = 202, type = "audio_hash", audioHashes = segHashes))

        // Early segment match -> 104_500 + 3_000 = 107_500ms
        simulatedTime = 5000L
        syncEngine.onAudioHashesExtracted(
            (0..11).map { AudioHashEntry(h = 5001 + it, t = it * 500L) },
            bufferDurationMs = 3000L
        )
        assertEquals(107_500L, (syncEngine.state.value as SyncState.MoviePlaying).currentMovieTimeMs)

        // Excluded zone hashes must not match
        syncEngine.forceResync()
        simulatedTime = 12_000L
        syncEngine.onAudioHashesExtracted(
            (0..11).map { AudioHashEntry(h = 6001 + it, t = it * 500L) },
            bufferDurationMs = 3000L
        )
        assertTrue(syncEngine.state.value is SyncState.FindingProgress)

        // Late segment match -> 609_000 + 3_000 = 612_000ms
        simulatedTime = 20_000L
        syncEngine.onAudioHashesExtracted(
            (0..11).map { AudioHashEntry(h = 7001 + it, t = it * 500L) },
            bufferDurationMs = 3000L
        )
        assertEquals(612_000L, (syncEngine.state.value as SyncState.MoviePlaying).currentMovieTimeMs)
    }
}
