package dev.spookcue.sync

import android.os.SystemClock
import dev.spookcue.BuildConfig
import dev.spookcue.audio.AcousticFingerprinter
import dev.spookcue.audio.AudioEnergyMeter
import dev.spookcue.data.model.AudioHashEntry
import dev.spookcue.data.model.MovieDetails
import dev.spookcue.data.model.MovieSyncData
import dev.spookcue.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

data class SyncDebugInfo(
    val lastText: String = "",
    val matchedTimeMs: Long? = null,
    val consecutiveMisses: Int = 0,
    val instantDb: Float = 0f,
    val stageName: String = "Idle",
    val syncMode: String = "audio_hash",
    val hashCount: Int = 0,
    val hashVotes: Int = 0,
    val hashRunnerUpVotes: Int = 0,
    val isEnergyDropped: Boolean = false,
    val audioOffsetMs: Long = 0L,
    val audioTimeScale: Double = 1.0
)

@Singleton
class SyncEngine @Inject constructor(
    val movieClock: MovieClock,
    val audioHashMatcher: AudioHashMatcher,
    val acousticFingerprinter: AcousticFingerprinter,
    val audioEnergyMeter: AudioEnergyMeter
) {
    companion object {
        private const val TAG = "SyncEngine"

        // Stage 1 Multi-Hypothesis Consensus & Span Thresholds
        private const val CANDIDATE_HISTORY_WINDOW_MS = 10_000L
        private const val TRAJECTORY_TOLERANCE_MS = 800L
        private const val MIN_CONFIRM_SPAN_STRONG_MS = 2_000L
        private const val MIN_CONFIRM_SPAN_MODERATE_MS = 3_000L
        private const val MAX_CANDIDATE_TRACKS = 16

        // Stage 2 Checkpoint & Drift Thresholds
        private const val PLAYING_BOUNDED_WINDOW_MS = 10_000L
        private const val DRIFT_CORRECTION_MIN_MS = 500L
        private const val DRIFT_CORRECTION_MAX_MS = 2_500L
        private const val DRIFT_MIN_VOTES = 10
        private const val DRIFT_MIN_RATIO = 2.0f
        private const val DRIFT_DAMPING_FACTOR = 0.15f
        private const val DRIFT_COOLDOWN_MS = 5_000L

        // Stage 3 Re-acquisition
        private const val PAUSE_LOCAL_WINDOW_MS = 30_000L

        // Post-lock validation & continuous active-audio sync-loss recovery
        private const val POST_LOCK_VALIDATION_WINDOW_MS = 30_000L
        private const val POST_LOCK_MISS_THRESHOLD = 22
        private const val SUSTAINED_LOSS_MISS_THRESHOLD = 28
    }

    internal var timeProvider: () -> Long = { SystemClock.elapsedRealtime() }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var tickerJob: Job? = null

    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
    val state: StateFlow<SyncState> = _state.asStateFlow()

    private val _debugInfo = MutableStateFlow(SyncDebugInfo())
    val debugInfo: StateFlow<SyncDebugInfo> = _debugInfo.asStateFlow()

    private val _syncHistory = MutableStateFlow<List<SyncHistoryRecord>>(emptyList())
    val syncHistory: StateFlow<List<SyncHistoryRecord>> = _syncHistory.asStateFlow()

    private val jsonSerializer by lazy { Json { prettyPrint = true } }

    fun recordSyncEvent(eventType: String, movieTimeMs: Long, confidence: Float = 1.0f, details: String = "") {
        if (!BuildConfig.SHOW_DEBUG_MENU) return
        val record = SyncHistoryRecord(
            timestampMs = System.currentTimeMillis(),
            eventType = eventType,
            syncMode = currentSyncData?.type ?: "audio_hash",
            movieTimeMs = movieTimeMs,
            confidence = confidence,
            details = details
        )
        _syncHistory.value = (_syncHistory.value + record).takeLast(100)
        val confStr = "%.2f".format(confidence)
        AppLogger.i(TAG, "[SYNC_HISTORY][$eventType] @ ${movieTimeMs / 1000}s (${record.syncMode}, conf: $confStr) - $details")
    }

    fun getSyncHistoryJson(): String {
        if (!BuildConfig.SHOW_DEBUG_MENU) return "[]"
        return jsonSerializer.encodeToString(_syncHistory.value)
    }

    fun clearHistory() {
        _syncHistory.value = emptyList()
    }

    private var currentMovie: MovieDetails? = null
    private var currentSyncData: MovieSyncData? = null
    private var consecutiveMissedCheckpoints = 0
    private var activeSoundscapeSustainedMs = 0L
    private var lastDriftCorrectionMs = 0L
    private var lockTimestampMs = 0L

    data class AcousticCandidate(
        val movieTimeMs: Long,
        val systemTimeMs: Long,
        val firstHitSystemTimeMs: Long,
        val votes: Int,
        val consensusHits: Int = 1
    )
    private val candidateTracks = mutableListOf<AcousticCandidate>()

    fun start(movie: MovieDetails, syncData: MovieSyncData) {
        AppLogger.i(
            TAG,
            "Starting Acoustic Landmark Sync for '${movie.title}' (hashes: ${syncData.audioHashes.size}, scares: ${movie.scares.size}, offset: ${movie.audioOffsetMs}ms, scale: ${movie.audioTimeScale}, segments: ${movie.audioSyncSegments.size})"
        )
        recordSyncEvent(
            "START",
            0L,
            1.0f,
            "Starting acoustic sync for '${movie.title}' (offset: ${movie.audioOffsetMs}ms, scale: ${movie.audioTimeScale})"
        )
        currentMovie = movie
        currentSyncData = syncData
        movieClock.reset()
        consecutiveMissedCheckpoints = 0
        activeSoundscapeSustainedMs = 0L
        lastDriftCorrectionMs = 0L
        lockTimestampMs = 0L
        candidateTracks.clear()

        audioHashMatcher.initIndex(
            entries = syncData.audioHashes,
            audioOffsetMs = movie.audioOffsetMs,
            audioTimeScale = movie.audioTimeScale,
            syncSegments = movie.audioSyncSegments
        )

        _debugInfo.value = SyncDebugInfo(
            stageName = "Stage 1: Finding Progress",
            syncMode = "audio_hash",
            audioOffsetMs = movie.audioOffsetMs,
            audioTimeScale = movie.audioTimeScale
        )

        _state.value = SyncState.FindingProgress(startedAtMs = timeProvider(), candidatesFound = 0)
        startTicker()
    }

    fun stop() {
        AppLogger.i(TAG, "Stopping SyncEngine")
        tickerJob?.cancel()
        tickerJob = null
        currentMovie = null
        currentSyncData = null
        audioHashMatcher.clear()
        candidateTracks.clear()
        movieClock.reset()
        consecutiveMissedCheckpoints = 0
        activeSoundscapeSustainedMs = 0L
        lockTimestampMs = 0L
        _state.value = SyncState.Idle
    }

    fun forceResync() {
        AppLogger.i(TAG, "Force resync requested")
        recordSyncEvent("RESYNC", 0L, 0f, "Force resync requested")
        candidateTracks.clear()
        movieClock.reset()
        consecutiveMissedCheckpoints = 0
        activeSoundscapeSustainedMs = 0L
        lastDriftCorrectionMs = 0L
        lockTimestampMs = 0L
        _state.value = SyncState.FindingProgress(startedAtMs = timeProvider(), candidatesFound = 0)
    }

    fun togglePause() {
        when (val s = _state.value) {
            is SyncState.MoviePlaying -> {
                AppLogger.i(TAG, "Manual pause requested")
                recordSyncEvent("PAUSE", movieClock.getCurrentMovieTimeMs(), 1.0f, "Manual pause requested")
                movieClock.freeze()
                _state.value = SyncState.MoviePaused(
                    pausedAtMovieTimeMs = movieClock.getCurrentMovieTimeMs(),
                    isManual = true
                )
            }
            is SyncState.MoviePaused -> {
                AppLogger.i(TAG, "Manual resume requested")
                recordSyncEvent("RESUME", movieClock.getCurrentMovieTimeMs(), 1.0f, "Manual resume requested")
                movieClock.resume()
                consecutiveMissedCheckpoints = 0
                _state.value = SyncState.MoviePlaying(
                    currentMovieTimeMs = movieClock.getCurrentMovieTimeMs(),
                    confidence = 1.0f,
                    nextScareCountdownMs = calculateNextScareCountdown()
                )
            }
            else -> Unit
        }
    }

    fun adjustClock(deltaMs: Long) {
        AppLogger.i(TAG, "Adjusting clock by ${deltaMs}ms")
        movieClock.adjustOffset(deltaMs)
        when (val s = _state.value) {
            is SyncState.MoviePlaying -> {
                _state.value = s.copy(
                    currentMovieTimeMs = movieClock.getCurrentMovieTimeMs(),
                    nextScareCountdownMs = calculateNextScareCountdown()
                )
            }
            is SyncState.MoviePaused -> {
                _state.value = s.copy(
                    pausedAtMovieTimeMs = movieClock.getCurrentMovieTimeMs()
                )
            }
            else -> Unit
        }
    }

    /**
     * Process acoustic hashes extracted from audio.
     */
    fun onAudioHashesExtracted(hashes: List<AudioHashEntry>, bufferDurationMs: Long = 3500L) {
        when (val currentState = _state.value) {
            is SyncState.FindingProgress -> {
                val now = timeProvider()
                // Prune expired candidate tracks outside the history window
                candidateTracks.removeAll { (now - it.systemTimeMs) > CANDIDATE_HISTORY_WINDOW_MS }

                val result = audioHashMatcher.match(hashes, bufferDurationMs)
                if (result != null) {
                    val ratio = when {
                        result.runnerUpScore > 0f -> result.score / result.runnerUpScore
                        result.runnerUpVotes > 0 -> result.votes.toFloat() / result.runnerUpVotes
                        else -> 999f
                    }

                    // Fast lock strictly for isolated clean match with zero runner-up votes (e.g. tests or pristine quiet audio).
                    val isFastLock = (result.runnerUpVotes == 0 && result.votes >= 12)

                    var consensusConfirmed = isFastLock
                    var newHits = 1
                    var spanMs = 0L

                    // Find the best existing track agreeing with forward playback trajectory
                    var matchedIdx = -1
                    var bestTrackHits = -1
                    var bestTrackError = Long.MAX_VALUE
                    for (idx in candidateTracks.indices) {
                        val track = candidateTracks[idx]
                        val deltaSystem = now - track.systemTimeMs
                        if (deltaSystem !in 0L..CANDIDATE_HISTORY_WINDOW_MS) continue
                        val deltaMovie = result.movieTimeMs - track.movieTimeMs
                        val error = abs(deltaMovie - deltaSystem)
                        if (deltaMovie >= 0L && error <= TRAJECTORY_TOLERANCE_MS) {
                            if (track.consensusHits > bestTrackHits ||
                                (track.consensusHits == bestTrackHits && error < bestTrackError)
                            ) {
                                matchedIdx = idx
                                bestTrackHits = track.consensusHits
                                bestTrackError = error
                            }
                        }
                    }

                    if (!consensusConfirmed && matchedIdx >= 0) {
                        val track = candidateTracks[matchedIdx]
                        newHits = track.consensusHits + 1
                        spanMs = now - track.firstHitSystemTimeMs
                        val meetsStrong = ratio >= 3.5f && result.votes >= 10 &&
                            newHits >= 2 && spanMs >= MIN_CONFIRM_SPAN_STRONG_MS
                        val meetsModerate = ratio >= 2.0f && result.votes >= 8 &&
                            newHits >= 3 && spanMs >= MIN_CONFIRM_SPAN_MODERATE_MS
                        if (meetsStrong || meetsModerate) {
                            consensusConfirmed = true
                        }
                    }

                    if (consensusConfirmed) {
                        candidateTracks.clear()
                        movieClock.snap(result.movieTimeMs)
                        consecutiveMissedCheckpoints = 0
                        lockTimestampMs = now
                        AppLogger.i(TAG, ">>> ACOUSTIC HASH LOCKED! Snapped to movie time: ${result.movieTimeMs / 1000}s (votes: ${result.votes}, ratio=%.1f, hits=$newHits, span=${spanMs}ms) <<<".format(ratio))
                        recordSyncEvent("LOCK", result.movieTimeMs, result.confidence, "Acoustic hash locked (votes: ${result.votes}, hits: $newHits, span: ${spanMs}ms)")
                        _state.value = SyncState.MoviePlaying(
                            currentMovieTimeMs = result.movieTimeMs,
                            confidence = result.confidence,
                            nextScareCountdownMs = calculateNextScareCountdown()
                        )
                    } else {
                        if (matchedIdx >= 0) {
                            val existing = candidateTracks[matchedIdx]
                            candidateTracks[matchedIdx] = AcousticCandidate(
                                movieTimeMs = result.movieTimeMs,
                                systemTimeMs = now,
                                firstHitSystemTimeMs = existing.firstHitSystemTimeMs,
                                votes = result.votes,
                                consensusHits = newHits
                            )
                            AppLogger.d(TAG, "Acoustic candidate @ ${result.movieTimeMs / 1000}s (votes: ${result.votes}, hits: $newHits, span: ${spanMs}ms) confirmed trajectory — awaiting lock")
                            recordSyncEvent("CANDIDATE", result.movieTimeMs, result.confidence, "Acoustic candidate (votes: ${result.votes}, hits: $newHits, span: ${spanMs}ms)")
                        } else {
                            // Keep independent tracks so a transient collision cannot clobber a real candidate
                            if (candidateTracks.size >= MAX_CANDIDATE_TRACKS) {
                                val oldestIdx = candidateTracks.indices.minByOrNull { candidateTracks[it].systemTimeMs }
                                if (oldestIdx != null) candidateTracks.removeAt(oldestIdx)
                            }
                            candidateTracks.add(
                                AcousticCandidate(
                                    movieTimeMs = result.movieTimeMs,
                                    systemTimeMs = now,
                                    firstHitSystemTimeMs = now,
                                    votes = result.votes,
                                    consensusHits = 1
                                )
                            )
                            AppLogger.d(TAG, "Acoustic candidate @ ${result.movieTimeMs / 1000}s (votes: ${result.votes}, tracks: ${candidateTracks.size}) registered — awaiting trajectory confirmation")
                        }
                        val bestHits = candidateTracks.maxOfOrNull { it.consensusHits } ?: newHits
                        _state.value = SyncState.FindingProgress(
                            candidatesFound = bestHits,
                            startedAtMs = currentState.startedAtMs
                        )
                    }
                }
            }

            is SyncState.MoviePlaying -> {
                val currentMovieTime = movieClock.getCurrentMovieTimeMs()
                val bounded = audioHashMatcher.matchBounded(
                    hashes,
                    currentMovieTime,
                    bufferDurationMs,
                    windowMs = PLAYING_BOUNDED_WINDOW_MS
                )
                if (bounded != null) {
                    consecutiveMissedCheckpoints = 0
                    val drift = bounded.movieTimeMs - currentMovieTime
                    val boundedRatio = when {
                        bounded.runnerUpScore > 0f -> bounded.score / bounded.runnerUpScore
                        bounded.runnerUpVotes > 0 -> bounded.votes.toFloat() / bounded.runnerUpVotes
                        else -> 999f
                    }
                    val now = timeProvider()
                    if (abs(drift) in DRIFT_CORRECTION_MIN_MS..DRIFT_CORRECTION_MAX_MS
                        && bounded.votes >= DRIFT_MIN_VOTES
                        && boundedRatio >= DRIFT_MIN_RATIO
                        && (now - lastDriftCorrectionMs) >= DRIFT_COOLDOWN_MS) {
                        val correction = (DRIFT_DAMPING_FACTOR * drift).toLong()
                        movieClock.adjustOffset(correction)
                        lastDriftCorrectionMs = now
                        AppLogger.d(TAG, "Applied acoustic hash drift correction: ${correction}ms (rawDrift=${drift}ms, votes=${bounded.votes}, ratio=%.1f)".format(boundedRatio))
                        recordSyncEvent("DRIFT", currentMovieTime, 1.0f, "Acoustic drift correction applied: ${correction}ms (rawDrift=${drift}ms, votes=${bounded.votes})")
                    }
                } else {
                    val isQuietScene = audioEnergyMeter.getInstantEnergyDb() > 0f && audioEnergyMeter.isEnergyDropped()
                    if (isQuietScene) {
                        AppLogger.d(TAG, "Skipping missed checkpoint during quiet/dropped audio energy")
                    } else {
                        consecutiveMissedCheckpoints++
                        val missDiag = audioHashMatcher.lastDiagnostics
                        AppLogger.d(TAG, "Acoustic bounded checkpoint missed ($consecutiveMissedCheckpoints active misses in a row; hashes=${hashes.size}, votes=${missDiag.bestVotes}, runnerUp=${missDiag.runnerUpVotes}, db=${"%.1f".format(audioEnergyMeter.getInstantEnergyDb())})")

                        val timeSinceLock = timeProvider() - lockTimestampMs
                        val failedPostLock = lockTimestampMs > 0L
                            && timeSinceLock <= POST_LOCK_VALIDATION_WINDOW_MS
                            && consecutiveMissedCheckpoints >= POST_LOCK_MISS_THRESHOLD
                        val sustainedLoss = consecutiveMissedCheckpoints >= SUSTAINED_LOSS_MISS_THRESHOLD

                        if (failedPostLock) {
                            AppLogger.w(TAG, "Post-lock validation FAILED: $consecutiveMissedCheckpoints consecutive misses within ${timeSinceLock}ms of lock — forcing resync")
                            recordSyncEvent("RESYNC", movieClock.getCurrentMovieTimeMs(), 0f,
                                "Post-lock validation failed ($consecutiveMissedCheckpoints misses in ${timeSinceLock}ms)")
                            forceResync()
                        } else if (sustainedLoss) {
                            AppLogger.w(TAG, "Sustained sync loss detected: $consecutiveMissedCheckpoints active misses in a row — forcing resync")
                            recordSyncEvent("RESYNC", movieClock.getCurrentMovieTimeMs(), 0f,
                                "Sustained sync loss ($consecutiveMissedCheckpoints active misses)")
                            forceResync()
                        }
                    }
                }
            }

            is SyncState.MoviePaused -> {
                val bounded = audioHashMatcher.matchBounded(hashes, currentState.pausedAtMovieTimeMs, bufferDurationMs, windowMs = PAUSE_LOCAL_WINDOW_MS)
                if (bounded != null) {
                    movieClock.snap(bounded.movieTimeMs)
                    consecutiveMissedCheckpoints = 0
                    AppLogger.i(TAG, ">>> ACOUSTIC HASH RESUMED! Snapped to ${bounded.movieTimeMs / 1000}s <<<")
                    recordSyncEvent("RESUME", bounded.movieTimeMs, bounded.confidence, "Acoustic hash resumed")
                    _state.value = SyncState.MoviePlaying(
                        currentMovieTimeMs = bounded.movieTimeMs,
                        confidence = bounded.confidence,
                        nextScareCountdownMs = calculateNextScareCountdown()
                    )
                }
            }

            else -> Unit
        }

        // Update debug state with live acoustic statistics only when debug menu is compiled in
        if (BuildConfig.SHOW_DEBUG_MENU) {
            val diag = audioHashMatcher.lastDiagnostics
            val stageStr = when (_state.value) {
                is SyncState.FindingProgress -> "Stage 1: Finding Progress"
                is SyncState.MoviePlaying -> "Stage 2: Movie Playing"
                is SyncState.MoviePaused -> "Stage 3: Movie Paused"
                else -> "Idle"
            }
            val instantDb = audioEnergyMeter.getInstantEnergyDb()
            val energyDropped = audioEnergyMeter.isEnergyDropped()
            _debugInfo.value = _debugInfo.value.copy(
                syncMode = "audio_hash",
                stageName = stageStr,
                hashCount = hashes.size,
                hashVotes = diag.bestVotes,
                hashRunnerUpVotes = diag.runnerUpVotes,
                matchedTimeMs = if (diag.bestEstimatedMovieTimeMs > 0) diag.bestEstimatedMovieTimeMs else null,
                instantDb = instantDb,
                isEnergyDropped = energyDropped,
                consecutiveMisses = consecutiveMissedCheckpoints,
                lastText = "Acoustic hashes: ${hashes.size} | Best votes: ${diag.bestVotes} (runner-up: ${diag.runnerUpVotes})"
            )
        }
    }

    fun simulateAcousticLock(movieTimeMs: Long = 600_000L) {
        recordSyncEvent("LOCK", movieTimeMs, 0.95f, "Simulated acoustic lock")
        movieClock.snap(movieTimeMs)
        candidateTracks.clear()
        consecutiveMissedCheckpoints = 0
        lockTimestampMs = timeProvider()
        _state.value = SyncState.MoviePlaying(
            currentMovieTimeMs = movieTimeMs,
            confidence = 0.95f,
            nextScareCountdownMs = calculateNextScareCountdown()
        )
        _debugInfo.value = _debugInfo.value.copy(
            syncMode = "audio_hash",
            stageName = "Stage 2: Movie Playing (Simulated)",
            hashVotes = 12,
            hashRunnerUpVotes = 2,
            matchedTimeMs = movieTimeMs,
            lastText = "Simulated Acoustic Lock @ ${movieTimeMs / 1000}s"
        )
    }

    fun simulateDrift(driftMs: Long) {
        movieClock.adjustOffset(driftMs)
        recordSyncEvent("DRIFT", movieClock.getCurrentMovieTimeMs(), 1.0f, "Simulated drift: ${driftMs}ms")
        _debugInfo.value = _debugInfo.value.copy(
            lastText = "Simulated Drift: ${driftMs}ms applied"
        )
    }

    private fun calculateNextScareCountdown(): Long? {
        val movie = currentMovie ?: return null
        val currentTime = movieClock.getCurrentMovieTimeMs()
        val nextScare = movie.scares
            .filter { it.resolvedTimeMs > currentTime }
            .minByOrNull { it.resolvedTimeMs }

        return nextScare?.let { it.resolvedTimeMs - currentTime }
    }

    fun tickOnce(now: Long = timeProvider()) {
        when (val s = _state.value) {
            is SyncState.FindingProgress -> {
                // Keep candidate state up to date
            }
            is SyncState.MoviePlaying -> {
                val currentMovieTime = movieClock.getCurrentMovieTimeMs()
                val nextScare = calculateNextScareCountdown()
                _state.value = s.copy(
                    currentMovieTimeMs = currentMovieTime,
                    nextScareCountdownMs = nextScare,
                    nextCheckpointInMs = null
                )
            }
            is SyncState.MoviePaused -> {
                // Tier 2 Fallback: If sustained loud movie soundscape has returned for >15s, but Tier 1 didn't match
                if (audioEnergyMeter.isMovieSoundscapeActive()) {
                    activeSoundscapeSustainedMs += 500L
                    if (activeSoundscapeSustainedMs >= 15_000L) {
                        AppLogger.w(TAG, "Sustained movie soundscape detected without Tier 1 match. Falling back to Stage 1 full search.")
                        activeSoundscapeSustainedMs = 0L
                        forceResync()
                    }
                } else {
                    activeSoundscapeSustainedMs = 0L
                }
            }
            else -> Unit
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                delay(500)
                tickOnce(timeProvider())
            }
        }
    }
}
