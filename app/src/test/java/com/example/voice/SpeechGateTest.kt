package com.example.voice

import org.junit.Assert.*
import org.junit.Test

class SpeechGateTest {
    private val quiet = ByteArray(960)
    private val loud = ByteArray(960) { if (it % 2 == 0) 0 else -8 }

    @Test fun ignoresBriefNoiseAndKeepsLeadIn() {
        val gate = SpeechGate()
        repeat(7) { assertFalse(gate.feed(loud)) }
        repeat(30) { assertFalse(gate.feed(quiet)) }
        repeat(7) { assertFalse(gate.feed(loud)) }
        assertTrue(gate.feed(loud))
        repeat(39) { gate.feed(quiet) }
        assertFalse(gate.done)
        gate.feed(quiet)
        assertTrue(gate.done)
        assertEquals(58 * 960, gate.audio().size)
        assertArrayEquals(loud, gate.audio().copyOfRange(10 * 960, 11 * 960))
    }

    @Test fun sustainedNoiseIsBounded() {
        val gate = SpeechGate()
        var triggers = 0
        repeat(600) { if (gate.feed(loud)) triggers++ }
        assertEquals(1, triggers)
        assertTrue(gate.done)
        assertEquals(480000, gate.audio().size)
    }
}
