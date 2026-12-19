package com.example

import com.example.data.model.VideoMotion
import com.example.data.model.ChatVideos
import com.example.data.model.ChatAudio
import org.junit.Assert.*
import org.junit.Test

class VideoMotionTest {
    private val still = IntArray(64 * 64) { 80 }
    private val gesture = still.copyOf().apply {
        for (y in 18..21) for (x in 26..31) this[y * 64 + x] = 180
    }

    @Test fun briefLocalChangeBeatsFlatLightAndCuts() {
        val mid = VideoMotion.candidate(500, 1500, still, gesture, still, null, null)!!
        assertEquals(1000L, mid.time)
        assertNull(mid.replace)
        assertNull(VideoMotion.candidate(500, 1500, still, still, gesture, null, null))
        assertNull(VideoMotion.candidate(500, 1500, still, IntArray(4096) { 160 }, still, null, null))
        assertNull(VideoMotion.candidate(500, 1500, still, IntArray(4096) { 80 + it % 7 }, still, null, null))
    }

    @Test fun fullBudgetOnlyReplacesRedundantInteriorSamples() {
        val safe = VideoMotion.candidate(1500, 2500, still, gesture, still, still, null)!!
        assertEquals(1500L, safe.replace)
        val unsafe = VideoMotion.candidate(500, 1500, still, gesture, still, null, null)!!
        assertEquals(listOf(safe), VideoMotion.select(listOf(unsafe, safe), 0, emptyList()))
        assertNull(VideoMotion.select(listOf(safe), 2, emptyList()).single().replace)
    }

    @Test fun speechAndMotionStayWithinTheBudget() {
        val base = ChatVideos.frameTimes(15042)
        val words = (1..14).map { ChatAudio.Word("test", it * 1000L - 80, it * 1000L + 80) }
        val speech = ChatVideos.extraTimes(base, words, 15042, 20)
        val candidates = (1..14).map { VideoMotion.Pick(it * 1000L, it) }
        val picks = VideoMotion.select(candidates, 5, speech).map { it.time }
        assertEquals(listOf(14000L, 13000L), picks)
        val extra = ChatVideos.extraTimes(base + picks, words, 15042, 20)
        assertEquals(3, extra.size)
        assertEquals(20, (base + picks + extra).distinct().size)
        assertTrue(VideoMotion.select(candidates, 1, speech).isEmpty())
        assertEquals(3, VideoMotion.select(candidates, 5, emptyList()).size)
    }

    @Test fun probesAreBoundedAndSpreadAcrossTheClip() {
        val times = ChatVideos.frameTimes(600000)
        val probes = VideoMotion.probes(times)
        assertEquals(23, probes.distinct().size)
        assertTrue(probes.take(6).last().first > 450000L)
        assertTrue(VideoMotion.probes(listOf(5L, 50L)).isEmpty())
        assertEquals(24, VideoMotion.probes((0L..100L).map { it * 1000 }).size)
    }
}
