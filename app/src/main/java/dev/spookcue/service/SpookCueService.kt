package dev.spookcue.service

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint
import dev.spookcue.alert.NotificationManager
import dev.spookcue.alert.ScareScheduler
import dev.spookcue.audio.AcousticFingerprinter
import dev.spookcue.audio.AudioCaptureManager
import dev.spookcue.data.model.MovieSyncData
import dev.spookcue.data.repository.MovieRepository
import dev.spookcue.sync.SyncEngine
import dev.spookcue.sync.SyncState
import dev.spookcue.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ActiveSyncSession(
    val tmdbId: Int,
    val title: String,
    val state: SyncState = SyncState.Idle
)

data class StoppedSyncEvent(
    val tmdbId: Int,
    val token: Long
)

@AndroidEntryPoint
class SpookCueService : Service() {

    @Inject
    lateinit var syncEngine: SyncEngine

    @Inject
    lateinit var audioCaptureManager: AudioCaptureManager

    @Inject
    lateinit var acousticFingerprinter: AcousticFingerprinter

    @Inject
    lateinit var scareScheduler: ScareScheduler

    @Inject
    lateinit var notificationManager: NotificationManager

    @Inject
    lateinit var movieRepository: MovieRepository

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wakeLock: PowerManager.WakeLock? = null
    private var syncJob: Job? = null
    private var activeTmdbId: Int = -1
    private var activeMovieTitle = "Audio Sync"

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_SYNC -> {
                val tmdbId = intent.getIntExtra(EXTRA_TMDB_ID, -1)
                val title = intent.getStringExtra(EXTRA_MOVIE_TITLE) ?: "Movie"
                val runtimeMs = intent.getLongExtra(EXTRA_RUNTIME_MS, 3 * 60 * 60 * 1000L)
                // Returning to the currently active movie must not restart or lose sync lock
                if (tmdbId > 0 && activeTmdbId == tmdbId && syncJob?.isActive == true) {
                    return START_NOT_STICKY
                }
                activeTmdbId = tmdbId
                activeMovieTitle = title
                _activeSession.value = if (tmdbId > 0) {
                    ActiveSyncSession(tmdbId = tmdbId, title = title, state = SyncState.Idle)
                } else {
                    null
                }
                startForegroundService(tmdbId, title, runtimeMs)
                startAcousticSync(tmdbId)
            }
            NotificationManager.ACTION_TOGGLE_PAUSE -> {
                syncEngine.togglePause()
            }
            NotificationManager.ACTION_FORCE_RESYNC -> {
                syncEngine.forceResync()
            }
            NotificationManager.ACTION_STOP_SERVICE, ACTION_STOP_SYNC -> {
                val stoppedId = activeTmdbId.takeIf { it > 0 } ?: intent.getIntExtra(EXTRA_TMDB_ID, -1)
                stopSync()
                if (stoppedId > 0) {
                    emitStoppedEvent(stoppedId)
                }
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopSync()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    private fun startForegroundService(tmdbId: Int, title: String, runtimeMs: Long) {
        val notification = notificationManager.buildNotification(tmdbId, title, SyncState.Idle)

        val foregroundType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }

        ServiceCompat.startForeground(
            this,
            NotificationManager.NOTIFICATION_ID,
            notification,
            foregroundType
        )

        val powerManager = getSystemService(POWER_SERVICE) as? PowerManager
        // Hold partial wake lock for the movie runtime plus a 30-min buffer for credits/pauses.
        val wakeTimeout = runtimeMs + 30 * 60 * 1000L
        wakeLock?.apply { if (isHeld) release() }
        wakeLock = powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SpookCue::ListeningWakeLock")?.apply {
            acquire(wakeTimeout)
        }
    }

    private fun startAcousticSync(tmdbId: Int) {
        audioCaptureManager.startCapture()

        syncJob?.cancel()
        syncJob = serviceScope.launch {
            // 1. Load Movie Details & Acoustic Sync Data
            if (tmdbId > 0) {
                val detailsResult = movieRepository.getMovieDetails(tmdbId)
                val syncDataResult = movieRepository.getMovieSyncData(tmdbId)

                detailsResult.onSuccess { movie ->
                    activeMovieTitle = movie.title
                    _activeSession.value = ActiveSyncSession(
                        tmdbId = tmdbId,
                        title = movie.title,
                        state = syncEngine.state.value
                    )
                    val syncData = syncDataResult.getOrElse {
                        MovieSyncData(tmdbId = tmdbId, type = "audio_hash")
                    }
                    AppLogger.i("SpookCueService", "Starting sync engine with acoustic mode for movie $tmdbId")
                    syncEngine.start(movie, syncData)
                    scareScheduler.startScheduling(movie.scares)
                    movieRepository.recordMovieSynced(tmdbId)
                }
            }

            // 2. Audio Processing Loop (primitive ShortArray sliding buffer — zero boxed List<Short> churn)
            launch {
                var pcmBuffer = ShortArray(INITIAL_BUFFER_CAPACITY)
                var bufferedSamples = 0
                val windowScratch = ShortArray(HASH_WINDOW_SAMPLES)

                audioCaptureManager.rawAudioFrames.collect { frame ->
                    val required = bufferedSamples + frame.size
                    if (required > pcmBuffer.size) {
                        var newCap = pcmBuffer.size * 2
                        while (newCap < required) newCap *= 2
                        pcmBuffer = pcmBuffer.copyOf(newCap)
                    }
                    System.arraycopy(frame, 0, pcmBuffer, bufferedSamples, frame.size)
                    bufferedSamples = required

                    if (bufferedSamples >= HASH_WINDOW_SAMPLES) {
                        val currentState = syncEngine.state.value
                        System.arraycopy(pcmBuffer, 0, windowScratch, 0, HASH_WINDOW_SAMPLES)
                        val hopSamples = if (currentState is SyncState.FindingProgress) {
                            FINDING_HOP_SAMPLES
                        } else {
                            TRACKING_HOP_SAMPLES
                        }
                        val remaining = bufferedSamples - hopSamples
                        if (remaining > 0) {
                            System.arraycopy(pcmBuffer, hopSamples, pcmBuffer, 0, remaining)
                        }
                        bufferedSamples = remaining.coerceAtLeast(0)

                        val hashes = acousticFingerprinter.extractFingerprintsFromShorts(windowScratch)
                        syncEngine.onAudioHashesExtracted(hashes, bufferDurationMs = 3500L)
                    }
                }
            }

            // 3. Notification updates, live active session updates & resync alert reset
            var prevState: SyncState = SyncState.Idle
            syncEngine.state.collect { state ->
                if ((prevState is SyncState.MoviePlaying || prevState is SyncState.MoviePaused)
                    && state is SyncState.FindingProgress
                ) {
                    scareScheduler.resetOnResync()
                }
                prevState = state
                if (activeTmdbId > 0) {
                    _activeSession.value = ActiveSyncSession(
                        tmdbId = activeTmdbId,
                        title = activeMovieTitle,
                        state = state
                    )
                }
                notificationManager.updateNotification(activeTmdbId, activeMovieTitle, state)
            }
        }
    }

    private fun stopSync() {
        audioCaptureManager.stopCapture()
        syncEngine.stop()
        scareScheduler.stopScheduling()
        syncJob?.cancel()
        syncJob = null
        activeTmdbId = -1
        _activeSession.value = null

        wakeLock?.apply {
            if (isHeld) release()
        }
        wakeLock = null
    }

    override fun onDestroy() {
        stopSync()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START_SYNC = "dev.spookcue.action.START_SYNC"
        const val ACTION_STOP_SYNC = "dev.spookcue.action.STOP_SYNC"
        const val EXTRA_TMDB_ID = "extra_tmdb_id"
        const val EXTRA_MOVIE_TITLE = "extra_movie_title"
        const val EXTRA_RUNTIME_MS = "extra_runtime_ms"

        private const val HASH_WINDOW_SAMPLES = 56000 // 3.5 s @ 16 kHz
        private const val FINDING_HOP_SAMPLES = 8000  // 0.5 s hop for faster Stage 1 lock acquisition
        private const val TRACKING_HOP_SAMPLES = 16000 // 1.0 s hop once locked to reduce battery/CPU use
        private const val INITIAL_BUFFER_CAPACITY = 65536

        private val _activeSession = MutableStateFlow<ActiveSyncSession?>(null)
        val activeSession: StateFlow<ActiveSyncSession?> = _activeSession.asStateFlow()

        private var stoppedEventCounter = 0L
        private val _lastStoppedEvent = MutableStateFlow<StoppedSyncEvent?>(null)
        val lastStoppedEvent: StateFlow<StoppedSyncEvent?> = _lastStoppedEvent.asStateFlow()

        fun emitStoppedEvent(tmdbId: Int) {
            stoppedEventCounter += 1L
            _lastStoppedEvent.value = StoppedSyncEvent(tmdbId = tmdbId, token = stoppedEventCounter)
        }

        fun consumeStoppedEvent(token: Long) {
            if (_lastStoppedEvent.value?.token == token) {
                _lastStoppedEvent.value = null
            }
        }
    }
}
