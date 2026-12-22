package dev.spookcue.audio

import dev.spookcue.data.model.AudioHashEntry
import dev.spookcue.sync.AudioHashMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class AcousticFingerprinterTest {

    private lateinit var fingerprinter: AcousticFingerprinter
    private lateinit var matcher: AudioHashMatcher

    @Before
    fun setUp() {
        fingerprinter = AcousticFingerprinter()
        matcher = AudioHashMatcher()
    }

    @Test
    fun testEncodeHashIntegrity() {
        val f1 = 45
        val f2 = 120
        val deltaFrames = 15

        val hash = fingerprinter.encodeHash(f1, f2, deltaFrames)
        val decodedF1 = hash and 0x1FF
        val decodedF2 = (hash shr 9) and 0x1FF
        val decodedDt = (hash shr 18) and 0x3F

        assertEquals(f1, decodedF1)
        assertEquals(f2, decodedF2)
        assertEquals(deltaFrames, decodedDt)
    }

    @Test
    fun testFingerprintExtractionFromDynamicMultiTone() {
        // Generate 3 seconds of 16kHz pulsed multi-frequency audio simulating speech/SFX transients
        val sampleRate = 16000
        val durationSec = 3
        val samples = FloatArray(sampleRate * durationSec) { i ->
            val t = i.toFloat() / sampleRate
            // Alternate pulsed bursts across distinct bands so temporal peaks emerge across dt zones
            val burstA = if ((i / 2560) % 2 == 0) sin(2.0 * PI * 440.0 * t) else 0.0
            val burstB = if (((i + 1280) / 3200) % 2 == 0) sin(2.0 * PI * 1200.0 * t) else 0.0
            val burstC = if (((i + 640) / 4000) % 2 == 0) sin(2.0 * PI * 2400.0 * t) else 0.0
            val env = kotlin.math.sin(PI * ((i % 2560).toDouble() / 2560.0))
            ((0.5 * burstA + 0.45 * burstB + 0.4 * burstC) * env).toFloat()
        }

        val hashes = fingerprinter.extractFingerprints(samples, startTimestampOffsetMs = 1000L)
        assertTrue("Expected extracted hashes from dynamic multi-frequency audio", hashes.isNotEmpty())
        assertTrue("Expected hashes to have valid timestamps", hashes.all { it.t >= 1000L })
        // Stratified / dt>=3 pairing must spread landmarks past dt <= 3
        val hasSpreadDt = hashes.any { ((it.h shr 18) and 0x3F) > 3 }
        assertTrue("Expected v2 landmarks spread past dt=3", hasSpreadDt)
    }

    @Test
    fun testRejectsBroadbandNoiseViaSnrGate() {
        val rng = Random(42)
        val samples = FloatArray(16000 * 2) { (rng.nextFloat() * 2f - 1f) * 0.25f }
        val hashes = fingerprinter.extractFingerprints(samples)
        // Calibrated per-band Rayleigh SNR thresholds reduce 2s broadband white noise ~10x vs v1 (~980 -> <150)
        // while preserving quiet dialogue recall under pocket muffling.
        assertTrue("Expected broadband noise to be strongly suppressed by per-band SNR gate (got ${hashes.size})", hashes.size < 200)
    }

    @Test
    fun testSkipsRedundantDt2Pairs() {
        val sampleRate = 16000
        val samples = FloatArray(sampleRate * 2) { i ->
            val t = i.toFloat() / sampleRate
            (0.5 * sin(2.0 * PI * 440.0 * t) + 0.4 * sin(2.0 * PI * 1200.0 * t)).toFloat()
        }
        val hashes = fingerprinter.extractFingerprints(samples)
        assertTrue("Expected hashes from multi-tone signal", hashes.isNotEmpty())
        assertTrue("Expected all hashes to satisfy dt >= MIN_DELTA_FRAMES (3)",
            hashes.all { ((it.h shr 18) and 0x3F) >= AcousticFingerprinter.MIN_DELTA_FRAMES })
    }

    @Test
    fun testMatcherConsensusVoting() {
        val referenceHashes = listOf(
            AudioHashEntry(h = 501, t = 10_000L),
            AudioHashEntry(h = 502, t = 10_300L),
            AudioHashEntry(h = 503, t = 10_600L),
            AudioHashEntry(h = 504, t = 10_900L),
            AudioHashEntry(h = 505, t = 11_200L),
            AudioHashEntry(h = 506, t = 11_500L),
            AudioHashEntry(h = 507, t = 11_800L),
            AudioHashEntry(h = 508, t = 12_100L),
            AudioHashEntry(h = 509, t = 12_400L)
        )
        matcher.initIndex(referenceHashes)

        // Capture buffer with 9 matching sample hashes at offset 10_000ms
        val sampleHashes = listOf(
            AudioHashEntry(h = 501, t = 0L),
            AudioHashEntry(h = 502, t = 300L),
            AudioHashEntry(h = 503, t = 600L),
            AudioHashEntry(h = 504, t = 900L),
            AudioHashEntry(h = 505, t = 1200L),
            AudioHashEntry(h = 506, t = 1500L),
            AudioHashEntry(h = 507, t = 1800L),
            AudioHashEntry(h = 508, t = 2100L),
            AudioHashEntry(h = 509, t = 2400L)
        )

        val result = matcher.match(sampleHashes, bufferDurationMs = 2400L)
        assertNotNull("Expected positive hash match", result)
        assertEquals(12_400L, result!!.movieTimeMs)
        assertEquals(9, result.votes)
    }

    @Test
    fun testRejectsStationarySameBinHum() {
        val sampleRate = 16000
        val durationSec = 2
        val samples = FloatArray(sampleRate * durationSec) { i ->
            val t = i.toFloat() / sampleRate
            (0.8f * kotlin.math.sin(2.0 * kotlin.math.PI * 440.0 * t)).toFloat()
        }
        val hashes = fingerprinter.extractFingerprints(samples)
        assertTrue(hashes.isEmpty())
    }

    @Test
    fun testMatcherDeduplicatesRepeatedHashesPerBucket() {
        // Same hash repeated 4 times near 10s in ref and 4 times near 0s in sample
        // Without dedup this would cast 16 votes; with dedup it casts at most 1 vote!
        val ref = (0..3).map { AudioHashEntry(h = 777, t = 10_000L + it * 10L) }
        val sample = (0..3).map { AudioHashEntry(h = 777, t = it * 10L) }
        matcher.initIndex(ref)
        val result = matcher.match(sample, bufferDurationMs = 3000L)
        assertNull("Repeated identical hash must not inflate past min votes", result)
        assertEquals(1, matcher.lastDiagnostics.bestVotes)
    }

    @Test
    fun testMatcherMergesAdjacent300msBoundarySplit() {
        // 5 hashes land at offset 10_130ms (bucket 34 -> 10_200ms) and 5 at 10_170ms (bucket 34? wait: 10_040 vs 10_160 splits across 33 & 34)
        // With boundary merging, all 10 combine and do NOT become their own runner-up!
        val ref = (0..4).map { i -> AudioHashEntry(h = 800 + i, t = 10_040L + i * 500L) } +
            (5..9).map { i -> AudioHashEntry(h = 800 + i, t = 10_160L + i * 500L) }
        val sample = (0..9).map { i -> AudioHashEntry(h = 800 + i, t = i * 500L) }
        matcher.initIndex(ref)

        val result = matcher.match(sample, bufferDurationMs = 3000L)
        assertNotNull("Split peak across 300ms boundary should merge and lock", result)
        assertEquals(10, result!!.votes)
        assertEquals(0, result.runnerUpVotes)
    }

    @Test
    fun testMatcherSoftIdfKeepsFreq25AndPrunesAbove35() {
        val ref = mutableListOf<AudioHashEntry>()
        // Hash 900 appears 25 times (retained under new cap 35)
        for (i in 0 until 25) ref.add(AudioHashEntry(h = 900, t = 10_000L + i * 10_000L))
        // Hash 901 appears 36 times (pruned above cap 35)
        for (i in 0 until 36) ref.add(AudioHashEntry(h = 901, t = 10_000L + i * 10_000L))
        // Add 7 unique companion hashes at 10_000ms so total with 900 = 8 votes
        for (k in 0 until 7) ref.add(AudioHashEntry(h = 910 + k, t = 10_500L + k * 200L))

        matcher.initIndex(ref)
        val sample = listOf(
            AudioHashEntry(h = 900, t = 0L),
            AudioHashEntry(h = 901, t = 0L)
        ) + (0 until 7).map { k -> AudioHashEntry(h = 910 + k, t = 500L + k * 200L) }

        val result = matcher.match(sample, bufferDurationMs = 3000L)
        assertNotNull("Expected match with 7 unique + 1 freq=25 hash (freq=36 pruned)", result)
        assertEquals(8, result!!.votes)
    }

    @Test
    fun testP95NormalizationResistsTransientImpulsePop() {
        val sampleRate = 16000
        val durationSec = 3
        // Quiet room-level pulsed multi-tone (peak ~600 out of 32768) plus a 100ms loud cough/bump spike (25000)
        val quietClean = ShortArray(sampleRate * durationSec) { i ->
            val t = i.toFloat() / sampleRate
            val burstA = if ((i / 2560) % 2 == 0) sin(2.0 * PI * 440.0 * t) else 0.0
            val burstB = if (((i + 1280) / 3200) % 2 == 0) sin(2.0 * PI * 1200.0 * t) else 0.0
            val burstC = if (((i + 640) / 4000) % 2 == 0) sin(2.0 * PI * 2400.0 * t) else 0.0
            val env = sin(PI * ((i % 2560).toDouble() / 2560.0))
            ((280.0 * burstA + 220.0 * burstB + 180.0 * burstC) * env).toInt().toShort()
        }
        val quietWithPop = quietClean.copyOf()
        for (i in 24000 until 25600) { // 100ms loud impulse bump (< 5% of 3s)
            val env = sin(PI * ((i - 24000).toDouble() / 1600.0))
            quietWithPop[i] = (quietWithPop[i] + (25000.0 * env)).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }

        val cleanHashes = fingerprinter.extractFingerprintsFromShorts(quietClean)
        val popHashes = fingerprinter.extractFingerprintsFromShorts(quietWithPop)
        assertTrue("Expected hashes from quiet pocket-level signal", cleanHashes.isNotEmpty())
        assertTrue(
            "Expected p95 normalization to preserve hashes despite 100ms impulse pop (clean=${cleanHashes.size}, pop=${popHashes.size})",
            popHashes.size >= cleanHashes.size / 2
        )
    }

    @Test
    fun testMatchBoundedRejectsWeak4VoteBurst() {
        val ref = (0 until 4).map { i -> AudioHashEntry(h = 1200 + i, t = 20_000L + i * 300L) }
        val sample = (0 until 4).map { i -> AudioHashEntry(h = 1200 + i, t = i * 300L) }
        matcher.initIndex(ref)
        val bounded = matcher.matchBounded(sample, expectedMovieTimeMs = 23_000L, bufferDurationMs = 3000L, windowMs = 8_000L)
        assertNull("matchBounded should reject 4-vote hits (minVotes = 5)", bounded)
    }

    @Test
    fun testMatchBoundedAccepts5UniqueVoteHitAndRejectsLowScoreBurst() {
        val uniqueRef = (0 until 5).map { i -> AudioHashEntry(h = 1300 + i, t = 20_000L + i * 300L) }
        val uniqueSample = (0 until 5).map { i -> AudioHashEntry(h = 1300 + i, t = i * 300L) }
        matcher.initIndex(uniqueRef)
        assertNotNull(
            "matchBounded should accept 5 unique votes calibrated to smooth IDF (score > 4.0)",
            matcher.matchBounded(uniqueSample, expectedMovieTimeMs = 23_000L, bufferDurationMs = 3000L, windowMs = 8_000L)
        )

        // 5 common hashes (freq=25 -> ~0.49 each, total score ~2.45 < 4.0f) must still be rejected
        val commonRef = mutableListOf<AudioHashEntry>()
        for (i in 0 until 5) {
            for (k in 0 until 25) {
                commonRef.add(AudioHashEntry(h = 1400 + i, t = 20_000L + i * 300L + k * 20_000L))
            }
        }
        val commonSample = (0 until 5).map { i -> AudioHashEntry(h = 1400 + i, t = i * 300L) }
        matcher.initIndex(commonRef)
        assertNull(
            "matchBounded should reject 5 high-frequency hashes with score < 4.0f",
            matcher.matchBounded(commonSample, expectedMovieTimeMs = 23_000L, bufferDurationMs = 3000L, windowMs = 8_000L)
        )
    }
}