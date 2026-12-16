package com.landonpatmore.yahoofantasybot.bot.utils

import com.landonpatmore.yahoofantasybot.bot.utils.CheckLoop.Companion.CHECK_INTERVAL_SECONDS
import com.landonpatmore.yahoofantasybot.bot.utils.CheckLoop.Companion.STALL_LIMIT_SECONDS
import io.reactivex.rxjava3.schedulers.TestScheduler
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit.SECONDS

/**
 * On Dec 12, 2026, the database restarted while a check was reading from it. The error
 * ended the interval, and no check ran again for four days while everything else did.
 */
class CheckLoopTest {

    private val checks = TestScheduler()
    private val watchdog = TestScheduler()
    private var restarts = 0
    private val loop = CheckLoop(checks, watchdog, { watchdog.now(SECONDS) }, { restarts++ })

    @Test
    fun `a check that throws is tried again on the next interval`() {
        var runs = 0
        loop.start {
            runs++
            if (runs == 1) throw IllegalStateException("The connection attempt failed.")
        }

        checks.advanceTimeBy(CHECK_INTERVAL_SECONDS * 2, SECONDS)

        assertEquals(3, runs)
    }

    @Test
    fun `an Error does not end the loop either`() {
        var runs = 0
        loop.start {
            runs++
            throw OutOfMemoryError("test")
        }

        checks.advanceTimeBy(CHECK_INTERVAL_SECONDS * 2, SECONDS)

        assertEquals(3, runs)
    }

    @Test
    fun `the process restarts once when checks stop finishing`() {
        // The check scheduler never advances, as if the first check had hung.
        loop.start { }

        watchdog.advanceTimeBy(STALL_LIMIT_SECONDS - 1, SECONDS)
        assertEquals(0, restarts)

        watchdog.advanceTimeBy(STALL_LIMIT_SECONDS, SECONDS)
        assertEquals(1, restarts)
    }

    @Test
    fun `an outage where every check fails does not restart the process`() {
        loop.start { throw IllegalStateException("Yahoo is down") }

        repeat((STALL_LIMIT_SECONDS * 3 / CHECK_INTERVAL_SECONDS).toInt()) {
            checks.advanceTimeBy(CHECK_INTERVAL_SECONDS, SECONDS)
            watchdog.advanceTimeBy(CHECK_INTERVAL_SECONDS, SECONDS)
        }

        assertEquals(0, restarts)
    }

    @Test
    fun `progress during a long check holds off the restart`() {
        loop.start { }

        repeat(5) {
            watchdog.advanceTimeBy(STALL_LIMIT_SECONDS / 2, SECONDS)
            loop.recordProgress()
        }

        assertEquals(0, restarts)
    }
}
