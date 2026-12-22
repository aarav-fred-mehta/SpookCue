package dev.spookcue.sync

import dev.spookcue.data.model.AudioHashEntry
import dev.spookcue.data.model.AudioSyncSegment
import dev.spookcue.util.AppLogger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Matches live acoustic landmark hashes against a movie's precomputed hash index
 * using deduplicated offset histogram voting (inspired by Wang 2003 / Shazam and Dejavu).
 *
 * Key design choices from multi-round pocket testing:
 * - 300 ms histogram buckets paired with adjacent-bucket merging prevent true peaks straddling
 *   a bin boundary from splitting their own vote count and becoming their own runner-up.
 * - Stop-word pruning (`MAX_KEY_OCCURRENCES = 35`) plus smooth IDF weighting suppress repetitive
 *   drones, air-conditioner hum, and recurring horror score motifs.
 * - Piecewise `AudioSyncSegment` and `audioTimeScale` map regional/PAL/logo-shifted reference
 *   audio onto canonical jump-scare timestamps without regenerating the scare database.
 */
@Singleton
class AudioHashMatcher @Inject constructor() {

    companion object {
        private const val TAG = "AudioHashMatcher"
        const val BUCKET_SIZE_MS = 300L // 300ms histogram resolution
        const val MIN_CONSENSUS_VOTES = 8 // Minimum unique peak pair alignments required for full search
        const val MIN_WEIGHTED_SCORE = 10.0f // Minimum uniqueness score required
        const val CONFIDENCE_RATIO_THRESHOLD = 2.0f // Primary merged window score vs runner-up score
        const val MAX_KEY_OCCURRENCES = 35 // Softer stop-word cap paired with smooth IDF decay
    }

    data class HashMatchResult(
        val movieTimeMs: Long,
        val confidence: Float,
        val votes: Int,
        val runnerUpVotes: Int = 0,
        val score: Float = 0f,
        val runnerUpScore: Float = 0f
    )

    data class HashMatchDiagnostics(
        val totalHashes: Int = 0,
        val bestVotes: Int = 0,
        val runnerUpVotes: Int = 0,
        val bestEstimatedMovieTimeMs: Long = 0L,
        val isMatch: Boolean = false
    )

    private class BucketStats {
        // Deduplicates sample hashes per bucket: each unique hash casts at most 1 vote per bucket
        val offsetByHash = mutableMapOf<Int, Long>()
        var score: Float = 0f
        var sumOffset: Long = 0L

        val votes: Int get() = offsetByHash.size

        fun addIfAbsent(hash: Int, offset: Long, weight: Float) {
            if (!offsetByHash.containsKey(hash)) {
                offsetByHash[hash] = offset
                score += weight
                sumOffset += offset
            }
        }
    }

    private data class ScoredHistogram(
        val votes: Int,
        val score: Float,
        val averageOffsetMs: Long,
        val runnerUpVotes: Int,
        val runnerUpScore: Float
    )

    private val indexTable = mutableMapOf<Int, LongArray>()
    private val keyFrequencyTable = mutableMapOf<Int, Int>()
    private var totalIndexedEntries = 0

    var lastDiagnostics: HashMatchDiagnostics = HashMatchDiagnostics()
        private set

    private fun resolveCanonicalTimeMs(
        hashTimeMs: Long,
        audioOffsetMs: Long,
        safeGlobalScale: Double,
        sortedSegments: List<AudioSyncSegment>
    ): Long? {
        val canonicalT = if (sortedSegments.isEmpty()) {
            ((hashTimeMs - audioOffsetMs) / safeGlobalScale).roundToLong()
        } else {
            var active: AudioSyncSegment? = null
            for (seg in sortedSegments) {
                if (hashTimeMs >= seg.startHashMs) {
                    active = seg
                } else {
                    break
                }
            }
            if (active == null) return null
            val endBound = active.endHashMs
            if (endBound != null && hashTimeMs >= endBound) return null
            val segScale = if (active.scale > 0.0 && active.scale.isFinite()) active.scale else 1.0
            ((hashTimeMs - active.offsetMs) / segScale).roundToLong()
        }
        return if (canonicalT >= 0L) canonicalT else null
    }

    /**
     * Initializes the lookup table for the movie's acoustic hashes with stop-word pruning,
     * translating source media timestamps to canonical DB time via [audioOffsetMs],
     * playback [audioTimeScale], and piecewise [syncSegments].
     */
    @Synchronized
    fun initIndex(
        entries: List<AudioHashEntry>,
        audioOffsetMs: Long = 0L,
        audioTimeScale: Double = 1.0,
        syncSegments: List<AudioSyncSegment> = emptyList()
    ) {
        indexTable.clear()
        keyFrequencyTable.clear()
        totalIndexedEntries = entries.size

        val safeScale = if (audioTimeScale > 0.0 && audioTimeScale.isFinite()) audioTimeScale else 1.0
        val sortedSegments = if (syncSegments.isNotEmpty()) {
            syncSegments.sortedBy { it.startHashMs }
        } else {
            emptyList()
        }

        val resolvedTimes = LongArray(entries.size) { idx ->
            resolveCanonicalTimeMs(entries[idx].t, audioOffsetMs, safeScale, sortedSegments) ?: -1L
        }

        // Count raw occurrences across valid movie body to detect repetitive drone/hum frequencies
        for (i in entries.indices) {
            if (resolvedTimes[i] < 0L) continue
            val h = entries[i].h
            keyFrequencyTable[h] = (keyFrequencyTable[h] ?: 0) + 1
        }

        var prunedKeys = 0
        var prunedHashes = 0
        var skippedOutOfRange = 0

        // Pre-allocate exact primitive LongArray buckets to avoid boxed Long / ArrayList churn
        val writeCursors = HashMap<Int, Int>(keyFrequencyTable.size)
        for ((h, freq) in keyFrequencyTable) {
            if (freq > MAX_KEY_OCCURRENCES) {
                prunedKeys++
            } else {
                indexTable[h] = LongArray(freq)
                writeCursors[h] = 0
            }
        }

        for (i in entries.indices) {
            val canonicalT = resolvedTimes[i]
            if (canonicalT < 0L) {
                skippedOutOfRange++
                continue
            }
            val h = entries[i].h
            val bucket = indexTable[h]
            if (bucket == null) {
                prunedHashes++
                continue
            }
            val cursor = writeCursors[h] ?: 0
            bucket[cursor] = canonicalT
            writeCursors[h] = cursor + 1
        }

        val retained = totalIndexedEntries - prunedHashes - skippedOutOfRange
        AppLogger.i(
            TAG,
            "Initialized acoustic hash index: $retained hashes retained (${indexTable.size} unique keys, offset=${audioOffsetMs}ms, scale=$safeScale, segments=${sortedSegments.size}, skipped=$skippedOutOfRange). Pruned $prunedKeys stop-word keys ($prunedHashes repetitive hashes)."
        )
    }

    @Synchronized
    fun clear() {
        indexTable.clear()
        keyFrequencyTable.clear()
        totalIndexedEntries = 0
        lastDiagnostics = HashMatchDiagnostics()
    }

    private fun computeKeyWeight(freq: Int): Float =
        (2.5f / sqrt(freq.toFloat() + 1.0f)).coerceIn(0.4f, 1.8f)

    /**
     * Populates an offset histogram for [sampleHashes], optionally restricted to [minOffset]..[maxOffset].
     * Shared by global Stage 1 search and bounded Stage 2/3 verification to avoid duplicated voting logic.
     */
    private fun buildOffsetHistogram(
        sampleHashes: List<AudioHashEntry>,
        minOffset: Long = Long.MIN_VALUE,
        maxOffset: Long = Long.MAX_VALUE
    ): Map<Long, BucketStats> {
        val histogram = mutableMapOf<Long, BucketStats>()
        for (sample in sampleHashes) {
            val movieTimestamps = indexTable[sample.h] ?: continue
            val freq = keyFrequencyTable[sample.h] ?: 1
            val weight = computeKeyWeight(freq)
            for (movieT in movieTimestamps) {
                val offset = movieT - sample.t
                if (offset in minOffset..maxOffset) {
                    val bucketIdx = (offset.toDouble() / BUCKET_SIZE_MS).roundToLong()
                    val stats = histogram.getOrPut(bucketIdx) { BucketStats() }
                    stats.addIfAbsent(sample.h, offset, weight)
                }
            }
        }
        return histogram
    }

    private fun scoreHistogram(histogram: Map<Long, BucketStats>): ScoredHistogram? {
        if (histogram.isEmpty()) return null

        var bestBucketIdx = 0L
        var bestNeighborIdx: Long? = null
        var bestVotes = 0
        var bestScore = -1f
        var bestAvgOffset = 0L

        // Merge each populated bucket with its stronger immediate neighbor (+/-1 bin),
        // deduplicating any hash that appeared in both bins to avoid boundary self-splitting.
        for ((bucketIdx, stats) in histogram) {
            val left = histogram[bucketIdx - 1L]
            val right = histogram[bucketIdx + 1L]
            val neighborIdx: Long?
            val neighbor: BucketStats?
            when {
                left == null && right == null -> {
                    neighborIdx = null
                    neighbor = null
                }
                right == null || (left != null && left.score >= right.score) -> {
                    neighborIdx = bucketIdx - 1L
                    neighbor = left
                }
                else -> {
                    neighborIdx = bucketIdx + 1L
                    neighbor = right
                }
            }

            var mergedVotes = stats.votes
            var mergedScore = stats.score
            var mergedSumOffset = stats.sumOffset

            if (neighbor != null) {
                for ((h, off) in neighbor.offsetByHash) {
                    if (!stats.offsetByHash.containsKey(h)) {
                        val freq = keyFrequencyTable[h] ?: 1
                        mergedVotes++
                        mergedScore += computeKeyWeight(freq)
                        mergedSumOffset += off
                    }
                }
            }

            if (mergedScore > bestScore || (mergedScore == bestScore && mergedVotes > bestVotes)) {
                bestScore = mergedScore
                bestVotes = mergedVotes
                bestBucketIdx = bucketIdx
                bestNeighborIdx = neighborIdx
                bestAvgOffset = if (mergedVotes > 0) mergedSumOffset / mergedVotes else 0L
            }
        }

        // Compute runner-up strictly outside the immediate neighborhood of the winning window
        // so a split true peak cannot become its own runner-up.
        var runnerUpScore = 0f
        var runnerUpVotes = 0
        for ((bucketIdx, stats) in histogram) {
            val nearPrimary = abs(bucketIdx - bestBucketIdx) <= 1L
            val nearNeighbor = bestNeighborIdx != null && abs(bucketIdx - bestNeighborIdx) <= 1L
            if (nearPrimary || nearNeighbor) continue
            if (stats.score > runnerUpScore || (stats.score == runnerUpScore && stats.votes > runnerUpVotes)) {
                runnerUpScore = stats.score
                runnerUpVotes = stats.votes
            }
        }

        return ScoredHistogram(
            votes = bestVotes,
            score = bestScore,
            averageOffsetMs = bestAvgOffset,
            runnerUpVotes = runnerUpVotes,
            runnerUpScore = runnerUpScore
        )
    }

    /**
     * Matches sample hashes against the entire movie index (Stage 1 / Global Search).
     * [sampleHashes]: hashes extracted from captured audio, with sample timestamps relative to buffer start (0..bufferDurationMs).
     * [bufferDurationMs]: the duration of the audio buffer (default 3500ms).
     */
    @Synchronized
    fun match(sampleHashes: List<AudioHashEntry>, bufferDurationMs: Long = 3500L): HashMatchResult? {
        if (indexTable.isEmpty() || sampleHashes.isEmpty()) {
            lastDiagnostics = HashMatchDiagnostics(totalHashes = sampleHashes.size)
            return null
        }

        val histogram = buildOffsetHistogram(sampleHashes)

        val scored = scoreHistogram(histogram)
        if (scored == null) {
            lastDiagnostics = HashMatchDiagnostics(totalHashes = sampleHashes.size)
            return null
        }

        val votes = scored.votes
        val score = scored.score
        val runnerUpScore = scored.runnerUpScore
        val runnerUpVotes = scored.runnerUpVotes
        val ratio = if (runnerUpScore > 0f) score / runnerUpScore else score
        val estimatedMovieTimeMs = (scored.averageOffsetMs + bufferDurationMs).coerceAtLeast(0L)

        val isLocked = votes >= MIN_CONSENSUS_VOTES && score >= MIN_WEIGHTED_SCORE &&
            (runnerUpScore == 0f || ratio >= CONFIDENCE_RATIO_THRESHOLD)
        val confidence = (score / (score + 10f)).coerceIn(0.5f, 1.0f)

        lastDiagnostics = HashMatchDiagnostics(
            totalHashes = sampleHashes.size,
            bestVotes = votes,
            runnerUpVotes = runnerUpVotes,
            bestEstimatedMovieTimeMs = estimatedMovieTimeMs,
            isMatch = isLocked
        )

        if (isLocked) {
            AppLogger.i(TAG, "Acoustic hash candidate! Votes=$votes (score=%.1f), runnerUpVotes=$runnerUpVotes (runnerScore=%.1f, ratio=%.1f), estTime=${estimatedMovieTimeMs / 1000}s".format(score, runnerUpScore, ratio))
            return HashMatchResult(
                movieTimeMs = estimatedMovieTimeMs,
                confidence = confidence,
                votes = votes,
                runnerUpVotes = runnerUpVotes,
                score = score,
                runnerUpScore = runnerUpScore
            )
        } else {
            AppLogger.d(TAG, "Acoustic candidate rejected: Votes=$votes (score=%.1f), runnerUpVotes=$runnerUpVotes (runnerScore=%.1f, ratio=%.1f), estTime=${estimatedMovieTimeMs / 1000}s".format(score, runnerUpScore, ratio))
        }

        return null
    }

    /**
     * Bounded matching: verifies whether sample hashes match near an expected movie timestamp (Stage 2/3).
     */
    @Synchronized
    fun matchBounded(
        sampleHashes: List<AudioHashEntry>,
        expectedMovieTimeMs: Long,
        bufferDurationMs: Long = 3500L,
        windowMs: Long = 8_000L,
        minVotes: Int = 5,
        minScore: Float = 4.0f,
        minRunnerUpRatio: Float = 1.4f
    ): HashMatchResult? {
        if (indexTable.isEmpty() || sampleHashes.isEmpty()) {
            lastDiagnostics = HashMatchDiagnostics(totalHashes = sampleHashes.size)
            return null
        }

        val expectedOffset = expectedMovieTimeMs - bufferDurationMs
        val minOffset = expectedOffset - windowMs
        val maxOffset = expectedOffset + windowMs

        val histogram = buildOffsetHistogram(sampleHashes, minOffset, maxOffset)

        val scored = scoreHistogram(histogram)
        if (scored == null) {
            lastDiagnostics = HashMatchDiagnostics(totalHashes = sampleHashes.size)
            return null
        }

        val votes = scored.votes
        val score = scored.score
        val runnerUpScore = scored.runnerUpScore
        val runnerUpVotes = scored.runnerUpVotes
        val ratio = if (runnerUpScore > 0f) score / runnerUpScore else score
        val estimatedMovieTimeMs = (scored.averageOffsetMs + bufferDurationMs).coerceAtLeast(0L)

        val isLocked = votes >= minVotes &&
            score >= minScore &&
            (runnerUpScore == 0f || ratio >= minRunnerUpRatio)

        lastDiagnostics = HashMatchDiagnostics(
            totalHashes = sampleHashes.size,
            bestVotes = votes,
            runnerUpVotes = runnerUpVotes,
            bestEstimatedMovieTimeMs = estimatedMovieTimeMs,
            isMatch = isLocked
        )

        if (isLocked) {
            return HashMatchResult(
                movieTimeMs = estimatedMovieTimeMs,
                confidence = (score / (score + 4f)).coerceIn(0.6f, 1.0f),
                votes = votes,
                runnerUpVotes = runnerUpVotes,
                score = score,
                runnerUpScore = runnerUpScore
            )
        }

        return null
    }
}
