package com.example.rig

import kotlin.random.Random

/** Opt-in clock for single-outfit, non-speaking capture runs; independent of device cadence. */
internal class RigProfilingClock {
    var frameIndex = 0L
        private set
    val seconds: Double get() = frameIndex.toDouble() / STEP_HZ
    fun advance() { frameIndex++ }
    fun newRandom(): Random = Random(SEED)

    companion object {
        const val SEED = 0x53544152
        const val STEP_HZ = 60
    }
}
