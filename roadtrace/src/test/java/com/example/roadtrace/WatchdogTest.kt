package com.example.roadtrace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchdogTest {
    private val now = 1_000_000L

    @Test fun looksEvery15MinutesWhileOn() =
        assertEquals(now + 15 * 60_000L, Watchdog.nextCheck(true, 0L, now))

    @Test fun ringsWhenATimedPauseEnds() =
        assertEquals(now + 500_000L, Watchdog.nextCheck(false, now + 500_000L, now))

    @Test fun ringsAtOnceWhenThePauseAlreadyEnded() =
        assertEquals(now + 1000L, Watchdog.nextCheck(false, now - 5L, now))

    @Test fun staysQuietWhenPausedUntilTurnedOn() = assertNull(Watchdog.nextCheck(false, 0L, now))
}
