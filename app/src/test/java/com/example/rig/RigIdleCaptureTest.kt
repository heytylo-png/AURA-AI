package com.example.rig

import org.junit.Assert.*
import org.junit.Test

class RigIdleCaptureTest {
    @Test fun matchesPanelCadenceAndReportsMeasuredNotWarmupFrames() {
        fun capture(hz: Float) = RigIdleCapture("cardigan", "idle", "full", 512, 512, hz, false, 0)
        assertEquals(16.6667, capture(60f).expectedIntervalMs, 0.001)
        assertEquals(11.1111, capture(90f).expectedIntervalMs, 0.001)
        assertEquals(16.6667, capture(120f).expectedIntervalMs, 0.001)
        val c = capture(60f)
        val first = RigIdleCapture.WARMUP_FRAMES
        for (i in 0L until first) assertFalse(c.sample(i, (i + 1) * 16_666_667, 500.0))
        assertFalse(c.sample(first, (first + 1) * 16_666_667, 500.0))
        for (i in 1..c.intervalCount) {
            assertEquals(i == c.intervalCount, c.sample(first + i, (first + i + 1) * 16_666_667, 1.0))
        }
        val report = c.report(false, 0, 0, 0, 0)
        assertTrue(report.contains("Completed"))
        assertTrue(report.contains("p50 1.000"))
        assertTrue(report.contains("Late producer intervals"))
    }
}
