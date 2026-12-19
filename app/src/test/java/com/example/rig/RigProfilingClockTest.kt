package com.example.rig

import org.junit.Assert.*
import org.junit.Test

class RigProfilingClockTest {
    @Test fun sessionsStartWithIdenticalSeedAndTime() {
        val a = RigProfilingClock()
        val b = RigProfilingClock()
        val ra = a.newRandom()
        val rb = b.newRandom()
        repeat(3600) { i ->
            assertEquals(i.toLong(), a.frameIndex)
            assertEquals(a.seconds, b.seconds, 0.0)
            assertEquals(ra.nextLong(), rb.nextLong())
            a.advance()
            // Reading time (e.g. skipped callbacks) does not advance it.
            repeat(3) { assertEquals(i.toDouble() / 60.0, b.seconds, 0.0) }
            b.advance()
        }
        assertEquals(60.0, a.seconds, 0.0)
    }
}
