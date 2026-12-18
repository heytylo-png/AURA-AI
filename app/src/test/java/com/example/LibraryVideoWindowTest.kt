package com.example

import com.example.ai.LibraryVideoWindow
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LibraryVideoWindowTest {
    @Test fun defaultsBoundAudioAndAllowFullVisualOverview() {
        val both = LibraryVideoWindow.parse(JSONObject(), 120_000)
        assertEquals(0L, both.startMs)
        assertEquals(60_000L, both.endMs)
        assertTrue(both.includesAudio && both.includesFrames)
        assertEquals(24, both.frameTimes().size)
        val frames = LibraryVideoWindow.parse(JSONObject().put("mode", "frames"), 120_000)
        assertEquals(120_000L, frames.endMs)
        assertFalse(frames.includesAudio)
        assertTrue(frames.frameTimes().all { it in 0L until 120_000L })
    }

    @Test fun laterWindowsUseAbsoluteFrameTimesAndAudioOnlyDoesNotSampleFrames() {
        val input = JSONObject().put("start_ms", 65_000).put("end_ms", 70_000).put("frame_count", 5)
        assertEquals(listOf(65_500L, 66_500L, 67_500L, 68_500L, 69_500L),
            LibraryVideoWindow.parse(input, 120_000).frameTimes())
        assertTrue(LibraryVideoWindow.parse(input.put("mode", "audio"), 120_000).frameTimes().isEmpty())
    }

    @Test fun invalidRangesAndOutOfBudgetRequestsAreRejected() {
        for (input in listOf(
            JSONObject().put("start_ms", -1),
            JSONObject().put("end_ms", 120_001),
            JSONObject().put("start_ms", 1000).put("end_ms", 999),
            JSONObject().put("end_ms", 60_001),
            JSONObject().put("frame_count", 25),
            JSONObject().put("start_ms", 0.5),
            JSONObject().put("mode", "unknown")
        )) {
            assertTrue(runCatching { LibraryVideoWindow.parse(input, 120_000) }.isFailure)
        }
    }

    @Test fun pcmCroppingExcludesAudioOutsideRequestedTime() {
        // Decoder buffer from 64.990s to 65.010s, rate 1000Hz. Keep only 65.000..65.004s.
        assertEquals(10 until 15, LibraryVideoWindow.pcmFrames(64_990_000L, 1000, 20, 65_000_000, 65_005_000))
        assertTrue(LibraryVideoWindow.pcmFrames(64_000_000L, 1000, 20, 65_000_000, 65_005_000).isEmpty())
        assertTrue(LibraryVideoWindow.pcmFrames(66_000_000L, 1000, 20, 65_000_000, 65_005_000).isEmpty())
    }
}
