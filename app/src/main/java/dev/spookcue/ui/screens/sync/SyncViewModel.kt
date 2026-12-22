package dev.spookcue.ui.screens.sync

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.spookcue.BuildConfig
import dev.spookcue.alert.ScareScheduler
import dev.spookcue.audio.AudioCaptureManager
import dev.spookcue.data.local.UserPreferencesManager
import dev.spookcue.data.model.MovieDetails
import dev.spookcue.data.repository.MovieRepository
import dev.spookcue.service.SpookCueService
import dev.spookcue.sync.SyncDebugInfo
import dev.spookcue.sync.SyncEngine
import dev.spookcue.sync.SyncHistoryRecord
import dev.spookcue.sync.SyncState
import dev.spookcue.ui.debug.DebugSyncActions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SyncViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val movieRepository: MovieRepository,
    private val syncEngine: SyncEngine,
    private val scareScheduler: ScareScheduler,
    private val audioCaptureManager: AudioCaptureManager,
    private val preferencesManager: UserPreferencesManager
) : ViewModel() {

    companion object {
        private const val TAG = "SyncViewModel"
    }

    private val _movie = MutableStateFlow<MovieDetails?>(null)
    val movie: StateFlow<MovieDetails?> = _movie.asStateFlow()

    val syncState: StateFlow<SyncState> = syncEngine.state

    private val _isPulsing = MutableStateFlow(false)
    val isPulsing: StateFlow<Boolean> = _isPulsing.asStateFlow()

    private val _revealedScareIds = MutableStateFlow<Set<String>>(emptySet())
    val revealedScareIds: StateFlow<Set<String>> = _revealedScareIds.asStateFlow()

    private val _isScreenOff = MutableStateFlow(false)
    val isScreenOff: StateFlow<Boolean> = _isScreenOff.asStateFlow()

    // Real-Time Audio Debug State (active only when -PshowDebugMenu=true)
    val rmsDb: StateFlow<Float> = audioCaptureManager.rmsDb

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    val debugInfo: StateFlow<SyncDebugInfo> = syncEngine.debugInfo
    val syncHistory: StateFlow<List<SyncHistoryRecord>> = syncEngine.syncHistory

    private val _isDebugVisible = MutableStateFlow(
        BuildConfig.SHOW_DEBUG_MENU && preferencesManager.isAudioDebug()
    )
    val isDebugVisible: StateFlow<Boolean> = _isDebugVisible.asStateFlow()

    init {
        viewModelScope.launch {
            scareScheduler.alertEvents.collect { event ->
                when (event) {
                    is ScareScheduler.AlertEvent.WarningLead -> {
                        if (event.scare.type.equals("major", ignoreCase = true)) {
                            _isPulsing.value = true
                        }
                    }
                    is ScareScheduler.AlertEvent.ScareNow -> {
                        _isPulsing.value = false
                    }
                    else -> Unit
                }
            }
        }
    }

    fun toggleDebugVisible() {
        if (!BuildConfig.SHOW_DEBUG_MENU) return
        _isDebugVisible.value = !_isDebugVisible.value
    }

    fun simulateAcousticLock(targetMovieTimeMs: Long = 600_000L) {
        if (!BuildConfig.SHOW_DEBUG_MENU) return
        syncEngine.simulateAcousticLock(targetMovieTimeMs)
    }

    fun simulateDrift(driftMs: Long) {
        if (!BuildConfig.SHOW_DEBUG_MENU) return
        syncEngine.simulateDrift(driftMs)
    }

    fun clearSyncHistory() {
        if (!BuildConfig.SHOW_DEBUG_MENU) return
        syncEngine.clearHistory()
    }

    fun exportSyncHistory(context: Context) {
        if (!BuildConfig.SHOW_DEBUG_MENU) return
        val json = syncEngine.getSyncHistoryJson()
        val movieTitle = _movie.value?.title ?: "Movie"
        DebugSyncActions.exportSyncHistory(context, json, movieTitle)
    }

    fun toggleScareRevealed(scareId: String) {
        val current = _revealedScareIds.value
        if (current.contains(scareId)) {
            _revealedScareIds.value = current - scareId
        } else {
            _revealedScareIds.value = current + scareId
        }
    }

    fun setScreenOff(enabled: Boolean) {
        _isScreenOff.value = enabled
    }

    fun toggleScreenOff() {
        _isScreenOff.value = !_isScreenOff.value
    }

    fun loadMovieAndStartSync(tmdbId: Int, syncModeOverride: String? = null) {
        viewModelScope.launch {
            val result = movieRepository.getMovieDetails(tmdbId)
            result.onSuccess { details ->
                _movie.value = details
                _isListening.value = true

                // If this movie is already actively syncing in the foreground service, re-attach without restarting
                if (SpookCueService.activeSession.value?.tmdbId == tmdbId) {
                    return@onSuccess
                }

                val intent = Intent(context, SpookCueService::class.java).apply {
                    action = SpookCueService.ACTION_START_SYNC
                    putExtra(SpookCueService.EXTRA_TMDB_ID, tmdbId)
                    putExtra(SpookCueService.EXTRA_MOVIE_TITLE, details.title)
                    putExtra(SpookCueService.EXTRA_RUNTIME_MS, details.runtimeMinutes * 60_000L)
                    putExtra(SpookCueService.EXTRA_SYNC_MODE, "audio_hash")
                }
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { e ->
                Log.e(TAG, "Failed to load movie details for tmdbId $tmdbId", e)
            }
        }
    }

    fun togglePause() {
        syncEngine.togglePause()
    }

    fun adjustOffset(deltaMs: Long) {
        syncEngine.adjustClock(deltaMs)
    }

    fun forceResync() {
        syncEngine.forceResync()
    }

    fun stop(tmdbId: Int = _movie.value?.tmdbId ?: -1) {
        val intent = Intent(context, SpookCueService::class.java).apply {
            action = SpookCueService.ACTION_STOP_SYNC
            if (tmdbId > 0) {
                putExtra(SpookCueService.EXTRA_TMDB_ID, tmdbId)
            }
        }
        if (SpookCueService.activeSession.value != null) {
            context.startService(intent)
        } else if (tmdbId > 0) {
            SpookCueService.emitStoppedEvent(tmdbId)
        }
        _isPulsing.value = false
        _isListening.value = false
    }
}
