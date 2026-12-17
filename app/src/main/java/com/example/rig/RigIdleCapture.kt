package com.example.rig

import java.util.Locale
import kotlin.math.ceil

/** Producer-side, fixed-frame-range summary; no per-frame allocation. Not presentation or CPU time. */
internal class RigIdleCapture(
    val outfit: String,
    val preset: String,
    val level: String,
    val width: Int,
    val height: Int,
    val refreshHz: Float,
    val gpuRequested: Boolean,
    val thermalStart: Int,
) {
    private val vsyncNs = 1e9 / refreshHz
    // Nominal cadence of the existing limiter; tolerate its integer-nanosecond rounding at 90 Hz.
    // Real callback spacing (including missed draws near that boundary) is what we measure.
    val expectedIntervalMs = vsyncNs * ceil((16_666_667.0 - vsyncNs / 2 - 2.0) / vsyncNs).coerceAtLeast(1.0) / 1e6
    val intervalCount = ceil(60_000.0 / expectedIntervalMs).toInt() + 1
    private val intervals = DoubleArray(intervalCount)
    private val wall = DoubleArray(intervalCount)
    var thermalMax = thermalStart
    private var start = 0L
    private var previous = 0L
    private var n = 0

    fun sample(index: Long, frameNs: Long, drawMs: Double): Boolean {
        if (index < WARMUP_FRAMES || n == intervalCount) return n == intervalCount
        if (previous == 0L) { start = frameNs; previous = frameNs; return false }
        intervals[n] = (frameNs - previous) / 1e6
        wall[n] = drawMs
        previous = frameNs
        n++
        return n == intervalCount
    }

    fun report(gpuActive: Boolean, gpuSamples: Long, dropped: Long, invalidated: Long, thermalEnd: Int): String {
        check(n == intervalCount)
        val duration = (previous - start) / 1e9
        val late = intervals.count { it > expectedIntervalMs * 1.5 }
        val i = intervals.sortedArray()
        val w = wall.sortedArray()
        fun summary(a: DoubleArray) = String.format(Locale.US, "p50 %.3f / p95 %.3f / p99 %.3f / max %.3f ms",
            a[((a.size - 1) * 0.50).toInt()], a[((a.size - 1) * 0.95).toInt()],
            a[((a.size - 1) * 0.99).toInt()], a.last())
        return buildString {
            appendLine("Starai idle producer pacing v1")
            appendLine("${if (thermalEnd >= 3) "Incomplete — thermal status severe or higher" else if (duration >= 60.0) "Completed" else "Incomplete — under 60 s"}; timers requested=$gpuRequested active-at-end=$gpuActive")
            appendLine("$outfit / $preset / $level; ${width}x$height; panel $refreshHz Hz")
            appendLine(String.format(Locale.US, "Frame indices %d–%d; %d intervals; %.3f s; %.2f fps", WARMUP_FRAMES, WARMUP_FRAMES + intervalCount, n, duration, n / duration))
            appendLine("Producer intervals: ${summary(i)}")
            appendLine("Draw wall time incl. swap: ${summary(w)}")
            appendLine(String.format(Locale.US, "Late producer intervals (> %.3f ms): %d", expectedIntervalMs * 1.5, late))
            appendLine("GPU samples=$gpuSamples dropped=$dropped invalidated=$invalidated (session totals, including warmup)")
            appendLine("Thermal start/max/end: $thermalStart/${maxOf(thermalMax, thermalEnd)}/$thermalEnd (-1 unavailable)")
            append("Producer only — not SurfaceFlinger presentation, GPU utilization or scheduled CPU time.")
        }
    }

    companion object { const val WARMUP_FRAMES = 120L }
}
