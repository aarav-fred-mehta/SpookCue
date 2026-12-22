package dev.spookcue.alert

import dev.spookcue.data.model.JumpScare
import dev.spookcue.sync.MovieClock
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScareSchedulerTest {

    @Test
    fun testResetOnResyncAllowsScareToFireAgain() = runBlocking {
        val now = 1_000L
        val clock = MovieClock().apply { timeProvider = { now } }
        var canceled = 0
        val scheduler = ScareScheduler(
            movieClock = clock,
            majorOnlyProvider = { false },
            leadTimeProvider = { 10 },
            onCancelHaptic = { canceled++ }
        )

        val scare = JumpScare(
            id = "scare_1",
            resolvedTimeMs = 100_000L,
            type = "major",
            description = "Test scare"
        )

        val emitted = mutableListOf<ScareScheduler.AlertEvent>()
        val collector = launch {
            scheduler.alertEvents.collect { emitted.add(it) }
        }
        yield()

        scheduler.startScheduling(listOf(scare))
        clock.snap(90_000L) // right at WarningLead (10s before 100s)
        scheduler.pollOnce()
        yield()
        assertEquals(1, emitted.count { it is ScareScheduler.AlertEvent.WarningLead })

        // Duplicate poll at same time must NOT fire again
        scheduler.pollOnce()
        yield()
        assertEquals(1, emitted.count { it is ScareScheduler.AlertEvent.WarningLead })

        // Simulate resync after a wrong lock: alerts must re-arm and haptic must cancel
        clock.reset()
        scheduler.pollOnce() // resets lastPollMovieTimeMs while clock is stopped
        scheduler.resetOnResync()
        assertTrue(canceled >= 1)

        // Real lock arrives near 90s again -> WarningLead must fire again
        clock.snap(90_000L)
        scheduler.pollOnce()
        yield()
        assertEquals(2, emitted.count { it is ScareScheduler.AlertEvent.WarningLead })

        scheduler.stopScheduling()
        collector.cancel()
    }
}
