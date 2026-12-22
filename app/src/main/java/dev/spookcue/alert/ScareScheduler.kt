package dev.spookcue.alert

import dev.spookcue.data.local.UserPreferencesManager
import dev.spookcue.data.model.JumpScare
import dev.spookcue.sync.MovieClock
import dev.spookcue.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ScareScheduler private constructor(
    private val movieClock: MovieClock,
    private val majorOnlyProvider: () -> Boolean,
    private val leadTimeProvider: () -> Int,
    private val onVibrateLead: (isMajor: Boolean) -> Unit,
    private val onVibrate5s: () -> Unit,
    private val onVibrate2s: () -> Unit,
    private val onCancelHaptic: () -> Unit
) {
    @Inject
    constructor(
        hapticManager: HapticManager,
        movieClock: MovieClock,
        preferencesManager: UserPreferencesManager
    ) : this(
        movieClock = movieClock,
        majorOnlyProvider = { preferencesManager.isMajorOnly() },
        leadTimeProvider = { preferencesManager.getLeadTime() },
        onVibrateLead = { isMajor ->
            if (isMajor) hapticManager.vibrateMajorLeadScare() else hapticManager.vibrateMinorScare()
        },
        onVibrate5s = { hapticManager.vibrateMajorScare5s() },
        onVibrate2s = { hapticManager.vibrateMajorScare2s() },
        onCancelHaptic = { hapticManager.cancel() }
    )

    internal constructor(
        movieClock: MovieClock,
        majorOnlyProvider: () -> Boolean,
        leadTimeProvider: () -> Int,
        onCancelHaptic: () -> Unit = {}
    ) : this(
        movieClock = movieClock,
        majorOnlyProvider = majorOnlyProvider,
        leadTimeProvider = leadTimeProvider,
        onVibrateLead = {},
        onVibrate5s = {},
        onVibrate2s = {},
        onCancelHaptic = onCancelHaptic
    )

    companion object {
        private const val TAG = "ScareScheduler"
    }

    sealed class AlertEvent {
        data class WarningLead(val scare: JumpScare, val leadTimeSeconds: Int) : AlertEvent()
        data class Warning5s(val scare: JumpScare) : AlertEvent()
        data class Warning2s(val scare: JumpScare) : AlertEvent()
        data class ScareNow(val scare: JumpScare) : AlertEvent()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var schedulerJob: Job? = null

    private val firedEvents = mutableSetOf<String>()
    private var activeScares: List<JumpScare> = emptyList()
    private var lastPollMovieTimeMs: Long = -1L

    private val _alertEvents = MutableSharedFlow<AlertEvent>(extraBufferCapacity = 16)
    val alertEvents: SharedFlow<AlertEvent> = _alertEvents.asSharedFlow()

    fun startScheduling(scares: List<JumpScare>) {
        activeScares = scares.sortedBy { it.resolvedTimeMs }
        firedEvents.clear()
        lastPollMovieTimeMs = -1L

        AppLogger.i(
            TAG,
            "Started scheduling ${activeScares.size} scares (lead=${leadTimeProvider()}s, majorOnly=${majorOnlyProvider()})"
        )

        schedulerJob?.cancel()
        schedulerJob = scope.launch {
            while (isActive) {
                delay(200)
                pollOnce()
            }
        }
    }

    internal suspend fun pollOnce() {
        if (!movieClock.isRunning) {
            lastPollMovieTimeMs = -1L
            return
        }

        val movieTime = movieClock.getCurrentMovieTimeMs()
        val majorOnly = majorOnlyProvider()
        val leadTimeSec = leadTimeProvider()
        val leadTimeMs = leadTimeSec * 1000L

        // Determine the scan range: from the last polled position to now.
        // This prevents missing alerts when the clock jumps (e.g. initial snap)
        // or advances faster than our poll interval.
        val scanFrom = if (lastPollMovieTimeMs < 0L) movieTime else lastPollMovieTimeMs
        lastPollMovieTimeMs = movieTime

        for (scare in activeScares) {
            val isMajor = scare.type.equals("major", ignoreCase = true)
            if (majorOnly && !isMajor) {
                continue // Skip minor scare when major-only filter is active
            }

            val remaining = scare.resolvedTimeMs - movieTime

            // Dynamic Lead Time Warning (e.g. 5s, 10s, 15s, 20s)
            val leadTriggerTime = scare.resolvedTimeMs - leadTimeMs
            if (remaining in (leadTimeMs - 500)..(leadTimeMs + 500)
                || (leadTriggerTime in scanFrom..movieTime)) {
                val key = "${scare.id}_lead_${leadTimeSec}"
                if (firedEvents.add(key)) {
                    onVibrateLead(isMajor)
                    AppLogger.i(
                        TAG,
                        "WarningLead fired for scare ${scare.id} (type=${scare.type}, lead=${leadTimeSec}s, movieTime=${movieTime / 1000}s)"
                    )
                    _alertEvents.emit(AlertEvent.WarningLead(scare, leadTimeSec))
                }
            }

            // 5s Warning
            val warn5sTriggerTime = scare.resolvedTimeMs - 5000L
            if ((remaining in 4500..5500 && isMajor && leadTimeSec > 5)
                || (isMajor && leadTimeSec > 5 && warn5sTriggerTime in scanFrom..movieTime)) {
                val key = "${scare.id}_5s"
                if (firedEvents.add(key)) {
                    onVibrate5s()
                    AppLogger.i(
                        TAG,
                        "Warning5s fired for scare ${scare.id} (movieTime=${movieTime / 1000}s)"
                    )
                    _alertEvents.emit(AlertEvent.Warning5s(scare))
                }
            }

            // 2s Warning
            val warn2sTriggerTime = scare.resolvedTimeMs - 2000L
            if ((remaining in 1500..2500 && isMajor && leadTimeSec > 2)
                || (isMajor && leadTimeSec > 2 && warn2sTriggerTime in scanFrom..movieTime)) {
                val key = "${scare.id}_2s"
                if (firedEvents.add(key)) {
                    onVibrate2s()
                    AppLogger.i(
                        TAG,
                        "Warning2s fired for scare ${scare.id} (movieTime=${movieTime / 1000}s)"
                    )
                    _alertEvents.emit(AlertEvent.Warning2s(scare))
                }
            }

            // Scare Now
            val scareNowTriggerTime = scare.resolvedTimeMs
            if (remaining in -200..300
                || (scareNowTriggerTime in scanFrom..movieTime)) {
                val key = "${scare.id}_now"
                if (firedEvents.add(key)) {
                    AppLogger.i(
                        TAG,
                        "ScareNow fired for scare ${scare.id} (type=${scare.type}, movieTime=${movieTime / 1000}s)"
                    )
                    _alertEvents.emit(AlertEvent.ScareNow(scare))
                }
            }
        }
    }

    /**
     * Re-arms alerts and clears sweep history after SyncEngine forces a resync,
     * ensuring a brief wrong lock past a scare cannot permanently silence it.
     */
    fun resetOnResync() {
        firedEvents.clear()
        lastPollMovieTimeMs = -1L
        onCancelHaptic()
        AppLogger.i(TAG, "Scheduler state reset after resync")
    }

    fun stopScheduling() {
        schedulerJob?.cancel()
        schedulerJob = null
        firedEvents.clear()
        activeScares = emptyList()
        lastPollMovieTimeMs = -1L
        onCancelHaptic()
    }
}
