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
    // Store originating Choreographer timestamps, not query-completion times. GPU data must
    // match the same submitted-frame window as the wall-time array (exclude the warmup anchor).
    private val measuredFrames = LongArray(if (gpuRequested) intervalCount else 0)
    private val gpuElapsedNs = LongArray(measuredFrames.size) { -1L }
    var measuredGpuCount = 0
        private set
    var thermalMax = thermalStart
    private var start = 0L
    private var previous = 0L
    private var n = 0

    fun sample(index: Long, frameNs: Long, drawMs: Double): Boolean {
        if (index < WARMUP_FRAMES || n == intervalCount) return n == intervalCount
        if (previous == 0L) { start = frameNs; previous = frameNs; return false }
        intervals[n] = (frameNs - previous) / 1e6
        wall[n] = drawMs
        if (gpuRequested) measuredFrames[n] = frameNs
        previous = frameNs
        n++
        return n == intervalCount
    }

    /** Queries may complete out of order or several frames later; accept exact frame identity once. */
    fun recordGpuSample(frameNs: Long, elapsedNs: Long) {
        if (!gpuRequested || elapsedNs < 0L || n == 0) return
        val i = measuredFrames.binarySearch(frameNs, fromIndex = 0, toIndex = n)
        if (i >= 0 && gpuElapsedNs[i] < 0L) {
            gpuElapsedNs[i] = elapsedNs
            measuredGpuCount++
        }
    }

    /** Allow the final in-flight samples to arrive naturally, never block or extend the measured window. */
    fun needsGpuTail(frameIndex: Long, gpuActive: Boolean): Boolean =
        gpuRequested && gpuActive && n == intervalCount && measuredGpuCount < intervalCount &&
            frameIndex < WARMUP_FRAMES + intervalCount + MAX_DRAIN_FRAMES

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
            appendLine("Starai idle producer pacing v2")
            appendLine("${if (thermalEnd >= 3) "Incomplete — thermal status severe or higher" else if (duration >= 60.0) "Completed" else "Incomplete — under 60 s"}; timers requested=$gpuRequested active-at-end=$gpuActive")
            appendLine("$outfit / $preset / $level; ${width}x$height; panel $refreshHz Hz")
            appendLine(String.format(Locale.US, "Frame indices %d–%d; %d intervals; %.3f s; %.2f fps", WARMUP_FRAMES, WARMUP_FRAMES + intervalCount, n, duration, n / duration))
            appendLine("Producer intervals: ${summary(i)}")
            appendLine("Draw wall time incl. swap: ${summary(w)}")
            appendLine(String.format(Locale.US, "Late producer intervals (> %.3f ms): %d", expectedIntervalMs * 1.5, late))
            if (!gpuRequested) {
                appendLine("GPU elapsed: not requested")
            } else {
                appendLine("GPU elapsed matched coverage: $measuredGpuCount/$intervalCount frames (indices ${WARMUP_FRAMES + 1}–${WARMUP_FRAMES + intervalCount})")
                val valid = gpuElapsedNs.filter { it >= 0L }.map { it / 1e6 }.toDoubleArray().sortedArray()
                if (valid.isEmpty()) appendLine("GPU elapsed: no valid measurements")
                else {
                    appendLine("GPU elapsed, clear/draw only: ${summary(valid)}")
                    if (measuredGpuCount != intervalCount) appendLine("Incomplete GPU coverage — do not use as a complete baseline.")
                }
            }
            appendLine("GPU samples=$gpuSamples dropped=$dropped invalidated=$invalidated (session totals, including warmup and tail)")
            appendLine("Thermal start/max/end: $thermalStart/${maxOf(thermalMax, thermalEnd)}/$thermalEnd (-1 unavailable)")
            append("Producer pacing and GPU query elapsed only — not SurfaceFlinger presentation, GPU utilization or scheduled CPU time.")
        }
    }

    companion object {
        const val WARMUP_FRAMES = 120L
        const val MAX_DRAIN_FRAMES = 60L
    }
}
