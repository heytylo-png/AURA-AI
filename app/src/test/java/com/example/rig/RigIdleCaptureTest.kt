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
        assertTrue(report.contains("GPU elapsed: not requested"))
    }

    @Test fun gpuResultsMatchExactMeasuredFramesIncludingDelayedTail() {
        val c = RigIdleCapture("cardigan", "idle", "full", 512, 512, 60f, true, 0)
        val anchor = RigIdleCapture.WARMUP_FRAMES
        fun ts(i: Long) = (i + 1) * 16_666_667L
        for (i in 0L..anchor) c.sample(i, ts(i), 1.0)
        c.recordGpuSample(ts(anchor), 50_000_000L) // interval anchor, not measured draw
        assertEquals(0, c.measuredGpuCount)
        for (j in 1..c.intervalCount) {
            val i = anchor + j
            c.sample(i, ts(i), 1.0)
            // Simulate a one-frame-delayed result for all except the final frame.
            if (j > 2) c.recordGpuSample(ts(i - 1), 250_000L)
        }
        // The first measured frame completes out of order after later frames.
        c.recordGpuSample(ts(anchor + 1), 250_000L)
        assertEquals(c.intervalCount - 1, c.measuredGpuCount)
        val last = anchor + c.intervalCount
        assertTrue(c.needsGpuTail(last, true))
        assertFalse(c.needsGpuTail(last, false))
        assertFalse(c.needsGpuTail(last + RigIdleCapture.MAX_DRAIN_FRAMES, true))
        c.recordGpuSample(ts(last - 1), 100_000_000L) // duplicate must not replace prior value
        c.recordGpuSample(ts(last) + 1L, 100_000_000L) // not an exact originating frame
        c.recordGpuSample(ts(last + 1), 100_000_000L) // tail submission, outside window
        c.recordGpuSample(ts(last), -1L) // invalid native sentinel
        assertEquals(c.intervalCount - 1, c.measuredGpuCount)
        val incomplete = c.report(true, c.measuredGpuCount.toLong(), 0, 0, 0)
        assertTrue(incomplete.contains("Incomplete GPU coverage"))
        c.recordGpuSample(ts(last), 500_000L)
        assertEquals(c.intervalCount, c.measuredGpuCount)
        assertFalse(c.needsGpuTail(last, true))
        val report = c.report(true, c.measuredGpuCount.toLong(), 0, 0, 0)
        assertTrue(report.contains("GPU elapsed matched coverage: ${c.intervalCount}/${c.intervalCount}"))
        assertTrue(report.contains("GPU elapsed, clear/draw only: p50 0.250 / p95 0.250 / p99 0.250 / max 0.500 ms"))
        assertFalse(report.contains("Incomplete GPU coverage"))
    }
}
