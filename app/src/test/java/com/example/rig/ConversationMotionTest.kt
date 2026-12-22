package com.example.rig

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.voice.VoiceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class ConversationMotionTest {
    private val assets = ApplicationProvider.getApplicationContext<Context>().assets
    private val shared = RigAssets.shared(assets)
    private fun rig(outfit: String = "cardigan", level: String = "full") =
        RigEngine(shared, RigAssets.pose(assets, outfit), live = false, rng = Random(10), level = level)

    @Test fun readingWrapsAtSixColumnsAndStopsOnPauseOrClear() {
        assertEquals(-1, readingColumn(0, true))
        assertEquals(-1, readingColumn(12, false))
        for (column in 0..5) {
            assertEquals(column, readingColumn(column * 5 + 1, true))
            assertEquals(column, readingColumn(column * 5 + 5, true))
        }
        assertEquals(0, readingColumn(31, true))
    }

    @Test fun voiceOwnsThePortraitUntilInterruptedThenEditingOverridesTheStream() {
        fun cue(voice: VoiceState, face: StarAttention? = null, column: Int = 2) =
            conversationCue(voice, face, generatingHere = true, hasTokens = true,
                readingPosition = column, reaction = StarAttention.SHRUG)
        assertEquals(StarAttention.LISTENING, cue(VoiceState.LISTENING, StarAttention.AMUSED))
        assertEquals(StarAttention.THINKING, cue(VoiceState.PROCESSING))
        assertEquals(StarAttention.SPEAKING, cue(VoiceState.SPEAKING, StarAttention.IDLE))
        assertEquals(StarAttention.AMUSED, cue(VoiceState.SPEAKING, StarAttention.AMUSED))
        assertEquals(StarAttention.TYPING, cue(VoiceState.IDLE))
        assertEquals(StarAttention.REPLYING, cue(VoiceState.IDLE, column = -1))
        assertEquals(StarAttention.THINKING, conversationCue(VoiceState.IDLE, null, true, false, -1, null))
        assertEquals(StarAttention.IDLE, conversationCue(VoiceState.IDLE, null, false, true, -1, null))
        assertEquals(StarAttention.NOD, conversationCue(VoiceState.IDLE, null, false, false, -1, StarAttention.NOD))
    }

    @Test fun gazeFollowsTheDraftAndSurvivesAnOutfitChangeMidTurn() {
        val coat = rig("painter_coat")
        coat.readingPosition = 0
        coat.attention = StarAttention.TYPING
        coat.advanceTo(0.45, 1e9)
        assertTrue(coat.lookX < -1.5)
        coat.readingPosition = 5
        coat.advanceTo(0.51)
        val cardigan = rig()
        cardigan.continueFrom(coat)
        assertEquals(5, cardigan.readingPosition)
        assertEquals(coat.headY, cardigan.headY, 1e-9)
        repeat(50) {
            coat.substep()
            cardigan.substep()
            assertEquals(coat.lookX, cardigan.lookX, 1e-9)
            assertEquals(coat.faceTurn, cardigan.faceTurn, 1e-9)
        }
        assertTrue(cardigan.lookX > 1.5)
        cardigan.advanceTo(1.9, 1e9)
        assertTrue(abs(cardigan.lookX) < 0.1)
    }

    @Test fun aStreamOfTokensDoesNotRestartTheReplyNod() {
        val star = rig()
        val idle = rig()
        star.attention = StarAttention.THINKING
        star.advanceTo(0.08)
        for (i in 1..90) {
            star.attention = StarAttention.REPLYING
            val t = 0.08 + i / 60.0
            star.advanceTo(t)
            idle.advanceTo(t)
            if (i == 25) assertTrue(star.headY - idle.headY > 1.0)
        }
        assertTrue(abs(star.headY - idle.headY) < 0.1)
        assertTrue(star.browLift in 0.75..0.85)
    }

    @Test fun listeningNodsAndSpeechCanBeInterruptedWithoutSnapping() {
        val star = rig()
        val idle = rig()
        star.attention = StarAttention.LISTENING
        star.advanceTo(0.89, 1e9)
        idle.advanceTo(0.89, 1e9)
        assertTrue(star.headY - idle.headY > 4.0)
        star.attention = StarAttention.SPEAKING
        star.speak("Go on, I am listening.")
        star.advanceTo(1.22, 1e9)
        idle.advanceTo(1.22, 1e9)
        assertTrue(star.headY - idle.headY > 2.0)
        val before = star.headY
        star.stopSpeaking()
        star.readingPosition = 0
        star.attention = StarAttention.TYPING
        star.substep()
        assertTrue(abs(before - star.headY) < 0.5)
        star.advanceTo(1.72, 1e9)
        assertEquals("closed", star.mouthState)
        assertTrue(star.faceTurn < -1.5)
    }

    @Test fun gentleAndStillSuppressHorizontalTrackingAndHeadTurns() {
        for (level in listOf("reduced", "off")) {
            val star = rig(level = level)
            star.attention = StarAttention.TYPING
            star.readingPosition = 0
            star.advanceTo(0.55, 1e9)
            assertEquals(0.0, star.lookX, 0.0)
            assertEquals(0.0, star.faceTurn, 0.0)
        }
    }
}
