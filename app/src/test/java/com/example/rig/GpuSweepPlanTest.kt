package com.example.rig

import org.junit.Assert.*
import org.junit.Test

class GpuSweepPlanTest {
    @Test fun separatesWarmupAndMeasuredFrames() {
        val p = GpuSweepPlan
        assertNull(p.measuredPhase(-1))
        for (phase in p.passes.indices) {
            val start = (phase * p.PHASE_FRAMES).toLong()
            assertNull(p.measuredPhase(start))
            assertNull(p.measuredPhase(start + p.WARMUP - 1))
            assertEquals(phase, p.measuredPhase(start + p.WARMUP))
            assertEquals(phase, p.measuredPhase(start + p.PHASE_FRAMES - 1))
        }
        assertNull(p.measuredPhase(p.totalFrames.toLong()))
    }
}
