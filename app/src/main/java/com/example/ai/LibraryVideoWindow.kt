package com.example.ai

import org.json.JSONObject
import kotlin.math.ceil

/** A bounded, half-open inspection window on the saved video's timeline. */
internal data class LibraryVideoWindow(
    val startMs: Long, val endMs: Long, val mode: String, val frameCount: Int
) {
    val includesFrames: Boolean get() = mode != "audio"
    val includesAudio: Boolean get() = mode != "frames"

    fun frameTimes(): List<Long> = if (!includesFrames) emptyList() else
        (0 until frameCount).map { i ->
            (startMs + ((i + 0.5) * (endMs - startMs) / frameCount).toLong()).coerceAtMost(endMs - 1)
        }.distinct()

    companion object {
        const val MAX_AUDIO_MS = 60_000L
        const val MAX_FRAMES = 24

        fun parse(input: JSONObject, durationMs: Long): LibraryVideoWindow {
            require(durationMs > 0 && durationMs <= Long.MAX_VALUE / 1000L) { "Couldn't determine the video duration." }
            val mode = input.optString("mode", "both")
            require(mode in listOf("both", "frames", "audio")) { "mode must be both, frames or audio." }
            fun integer(key: String, default: Long): Long {
                if (!input.has(key)) return default
                val value = input.opt(key)
                require(value is Number && value.toDouble().isFinite() &&
                    value.toDouble() == value.toLong().toDouble()) { "$key must be an integer." }
                return value.toLong()
            }
            val start = integer("start_ms", 0)
            require(start >= 0 && start < durationMs) { "start_ms is outside the video." }
            val defaultEnd = if (mode == "frames") durationMs else start + minOf(MAX_AUDIO_MS, durationMs - start)
            val end = integer("end_ms", defaultEnd)
            require(end > start && end <= durationMs) { "end_ms must be after start_ms and within the video ($durationMs ms)." }
            require(mode == "frames" || end - start <= MAX_AUDIO_MS) {
                "Audio inspection is limited to 60 seconds per window. Request a shorter interval."
            }
            val count = integer("frame_count", ((end - start) / 1000).coerceIn(1, MAX_FRAMES.toLong()))
            require(count in 1L..MAX_FRAMES.toLong()) { "frame_count must be between 1 and $MAX_FRAMES." }
            return LibraryVideoWindow(start, end, mode, count.toInt())
        }

        /** PCM frame indices whose presentation times lie within [startUs, endUs). */
        fun pcmFrames(bufferUs: Long, rate: Int, frames: Int, startUs: Long, endUs: Long): IntRange {
            require(rate > 0 && frames >= 0 && endUs > startUs)
            fun index(timeUs: Long): Int =
                ceil((timeUs.toDouble() - bufferUs.toDouble()) * rate / 1_000_000.0)
                    .coerceIn(0.0, frames.toDouble()).toInt()
            return index(startUs) until index(endUs)
        }
    }
}
