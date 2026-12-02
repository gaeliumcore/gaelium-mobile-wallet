package io.gaelium.wallet.security

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InactivityTimerTest {

    @Test
    fun `timer fires after timeout`() = runTest {
        var fired = 0
        val timer = InactivityTimer(this, 5000L) { fired++ }

        timer.start()
        advanceTimeBy(4999L)
        runCurrent()
        assertEquals(0, fired)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(1, fired)
    }

    @Test
    fun `cancel prevents fire`() = runTest {
        var fired = 0
        val timer = InactivityTimer(this, 5000L) { fired++ }

        timer.start()
        advanceTimeBy(3000L)
        timer.cancel()
        advanceTimeBy(10000L)
        runCurrent()
        assertEquals(0, fired)
    }

    @Test
    fun `reset restarts the countdown`() = runTest {
        var fired = 0
        val timer = InactivityTimer(this, 5000L) { fired++ }

        timer.start()
        advanceTimeBy(4000L)
        runCurrent()
        timer.reset()
        advanceTimeBy(4000L)
        runCurrent()
        assertEquals("Should not have fired yet after reset", 0, fired)
        advanceTimeBy(1000L)
        runCurrent()
        assertEquals("Should fire after full timeout from reset", 1, fired)
    }

    @Test
    fun `cancel on idle timer is safe`() = runTest {
        val timer = InactivityTimer(this, 5000L) { }
        timer.cancel()
    }

    /** A second start() cancels the first timer. */
    @Test
    fun `a second start cancels the first timer`() = runTest {
        var fired = 0
        val timer = InactivityTimer(this, 5000L) { fired++ }

        timer.start()
        advanceTimeBy(3000L)
        timer.start() // must replace the first countdown, not add a second one
        advanceTimeBy(2500L)
        runCurrent()
        assertEquals("the first timer (due at 5000) must have been cancelled", 0, fired)
        advanceTimeBy(2500L)
        runCurrent()
        assertEquals("only the second timer fires, once", 1, fired)
        advanceTimeBy(20_000L)
        runCurrent()
        assertEquals(1, fired)
    }
}
