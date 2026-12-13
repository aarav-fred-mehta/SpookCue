package dev.spookcue.alert

import dev.spookcue.data.local.UserPreferencesManager
import dev.spookcue.data.model.JumpScare
import dev.spookcue.sync.MovieClock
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
class ScareScheduler @Inject constructor(
    private val hapticManager: HapticManager,
    private val movieClock: MovieClock,
    private val preferencesManager: UserPreferencesManager
) {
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

        schedulerJob?.cancel()
        schedulerJob = scope.launch {
            while (isActive) {
                delay(200)
                if (!movieClock.isRunning) continue

                val movieTime = movieClock.getCurrentMovieTimeMs()
                val majorOnly = preferencesManager.isMajorOnly()
                val leadTimeSec = preferencesManager.getLeadTime()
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

                    // For each alert tier, check using both the instantaneous window
                    // AND a swept range to catch alerts skipped between polls.
                    // Swept check: did the trigger point fall between scanFrom and movieTime?

                    // Dynamic Lead Time Warning (e.g. 5s, 10s, 15s, 20s)
                    val leadTriggerTime = scare.resolvedTimeMs - leadTimeMs
                    if (remaining in (leadTimeMs - 500)..(leadTimeMs + 500)
                        || (leadTriggerTime in scanFrom..movieTime)) {
                        val key = "${scare.id}_lead_${leadTimeSec}"
                        if (firedEvents.add(key)) {
                            if (isMajor) {
                                hapticManager.vibrateMajorLeadScare()
                            } else {
                                hapticManager.vibrateMinorScare()
                            }
                            _alertEvents.emit(AlertEvent.WarningLead(scare, leadTimeSec))
                        }
                    }

                    // 5s Warning
                    val warn5sTriggerTime = scare.resolvedTimeMs - 5000L
                    if ((remaining in 4500..5500 && isMajor && leadTimeSec > 5)
                        || (isMajor && leadTimeSec > 5 && warn5sTriggerTime in scanFrom..movieTime)) {
                        val key = "${scare.id}_5s"
                        if (firedEvents.add(key)) {
                            hapticManager.vibrateMajorScare5s()
                            _alertEvents.emit(AlertEvent.Warning5s(scare))
                        }
                    }

                    // 2s Warning
                    val warn2sTriggerTime = scare.resolvedTimeMs - 2000L
                    if ((remaining in 1500..2500 && isMajor && leadTimeSec > 2)
                        || (isMajor && leadTimeSec > 2 && warn2sTriggerTime in scanFrom..movieTime)) {
                        val key = "${scare.id}_2s"
                        if (firedEvents.add(key)) {
                            hapticManager.vibrateMajorScare2s()
                            _alertEvents.emit(AlertEvent.Warning2s(scare))
                        }
                    }

                    // Scare Now
                    val scareNowTriggerTime = scare.resolvedTimeMs
                    if (remaining in -200..300
                        || (scareNowTriggerTime in scanFrom..movieTime)) {
                        val key = "${scare.id}_now"
                        if (firedEvents.add(key)) {
                            _alertEvents.emit(AlertEvent.ScareNow(scare))
                        }
                    }
                }
            }
        }
    }

    fun stopScheduling() {
        schedulerJob?.cancel()
        schedulerJob = null
        firedEvents.clear()
        activeScares = emptyList()
        lastPollMovieTimeMs = -1L
        hapticManager.cancel()
    }
}
