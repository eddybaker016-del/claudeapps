package com.example.roadtrace

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedLineTest {
    private val minute = 60_000L
    private val now = 1_000 * minute

    @Test fun `nothing waiting sends no signal`() =
        assertFalse(RedLine.shouldAsk(now, 0, emptySet(), emptySet()))

    @Test fun `first press sends the signal`() =
        assertTrue(RedLine.shouldAsk(now, 0, emptySet(), setOf("a")))

    @Test fun `pressing again for the same drives waits ten minutes`() {
        assertFalse(RedLine.shouldAsk(now, now - 9 * minute, setOf("a", "b"), setOf("a")))
        assertTrue(RedLine.shouldAsk(now, now - 10 * minute, setOf("a", "b"), setOf("a")))
    }

    @Test fun `a new drive sends a new signal at once`() =
        assertTrue(RedLine.shouldAsk(now, now - minute, setOf("a"), setOf("a", "b")))

    @Test fun `a phone clock moved back does not block the button`() =
        assertTrue(RedLine.shouldAsk(now, now + 60 * minute, setOf("a"), setOf("a")))

    @Test fun `the tag is what the scheduled task looks for`() =
        assertTrue(Regex("""redline-request-\d{8}-\d{6}""").matches(RedLine.tag(now)))
}
