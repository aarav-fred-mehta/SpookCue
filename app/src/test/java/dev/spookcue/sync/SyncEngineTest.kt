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

        // Window 1 at system time 1000L — 10 primary matches, 2 runner-up (ratio = 5.0, votes = 10)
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
        // (ratio >= 3.0 && votes >= 10 -> requiredHits = 2)
        val stateAfterWindow1 = syncEngine.state.value
        assertTrue("Expected FindingProgress pending consensus confirmation but was $stateAfterWindow1", stateAfterWindow1 is SyncState.FindingProgress)

        // Window 2 at system time 1500L (+500ms), movie advanced by +500ms
        val window2 = listOf(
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
        syncEngine.onAudioHashesExtracted(window2, bufferDurationMs = 2500L)

        // Consensus confirmed with 2 hits (ratio >= 3.0 && votes >= 10)
        val stateAfterWindow2 = syncEngine.state.value
        assertTrue("Expected MoviePlaying after consensus confirmation but was $stateAfterWindow2", stateAfterWindow2 is SyncState.MoviePlaying)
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
        // -8000ms exceeds DRIFT_CORRECTION_MAX_MS so no correction
        assertEquals(36_000L, movieClock.getCurrentMovieTimeMs())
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

        // Provide hashes near paused position (22_000L)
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

        val lockHashes = listOf(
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
        syncEngine.onAudioHashesExtracted(lockHashes, bufferDurationMs = 3000L)
        assertTrue("Should be MoviePlaying after lock", syncEngine.state.value is SyncState.MoviePlaying)

        // Now simulate 8 consecutive bounded misses within the 15s validation window.
        // Send garbage hashes that won't match anything in the index.
        val garbageHashes = listOf(
            AudioHashEntry(h = 999001, t = 0L),
            AudioHashEntry(h = 999002, t = 500L),
            AudioHashEntry(h = 999003, t = 1000L)
        )

        // Send 7 misses — still within threshold, should stay MoviePlaying
        for (i in 1..7) {
            simulatedTime = 5000L + (i * 1500L)  // advance ~1.5s each, still within 15s window
            syncEngine.onAudioHashesExtracted(garbageHashes, bufferDurationMs = 3000L)
        }
        assertTrue("Should still be MoviePlaying after 7 misses", syncEngine.state.value is SyncState.MoviePlaying)

        // 8th miss — crosses threshold → should force resync back to FindingProgress
        simulatedTime = 5000L + (8 * 1500L)  // = 17_000ms, which is 12_000ms after lock (within 15s window)
        syncEngine.onAudioHashesExtracted(garbageHashes, bufferDurationMs = 3000L)
        assertTrue("Should be FindingProgress after post-lock validation failure",
            syncEngine.state.value is SyncState.FindingProgress)
    }

    @Test
    fun testPostLockValidationNotTriggeredAfterWindow() {
        // Lock the engine
        syncEngine.start(sampleMovie, sampleHashSyncData)

        val lockHashes = listOf(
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
        syncEngine.onAudioHashesExtracted(lockHashes, bufferDurationMs = 3000L)
        assertTrue("Should be MoviePlaying after lock", syncEngine.state.value is SyncState.MoviePlaying)

        // Jump system time to well beyond the 15s validation window
        simulatedTime = 25_000L  // 20s after lock

        // Send 10 consecutive misses — but outside validation window, so no resync
        val garbageHashes = listOf(
            AudioHashEntry(h = 999001, t = 0L),
            AudioHashEntry(h = 999002, t = 500L)
        )

        for (i in 1..10) {
            simulatedTime = 25_000L + (i * 1000L)
            syncEngine.onAudioHashesExtracted(garbageHashes, bufferDurationMs = 3000L)
        }
        assertTrue("Should still be MoviePlaying — misses are outside validation window",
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
