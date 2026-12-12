package com.example

import com.example.ai.AuraPrompt
import com.example.ai.FeelTag
import com.example.ai.Feeling
import com.example.ai.MoodPrompt
import com.example.ai.MoodState
import com.example.data.model.AiIdentityConfig
import com.example.ui.components.Mascot
import com.example.ui.components.StaraiMood
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The mood Star keeps between replies: her tag, how long it lasts, and where it shows. */
class StarMoodTest {
    private val now = 1_800_000_000_000L

    @Test fun parsesHerMoodAndHidesTheTag() {
        val p = FeelTag.parse("Oh, you finished it? Fine. I'm impressed. <<feel:smug|he finally finished the thing>>")
        assertEquals("Oh, you finished it? Fine. I'm impressed.", p.text)
        assertEquals(Feeling.SMUG, p.choice?.feeling)
        assertEquals("he finally finished the thing", p.choice?.reason)
        assertNull(FeelTag.parse("hm <<feel:ecstatic>>").choice)
        assertEquals("hm", FeelTag.parse("hm <<feel:ecstatic>>").text)
    }

    @Test fun otherTagsAreLeftForTheirOwnParsersAndStreamingHidesHalfTags() {
        val p = FeelTag.parse("ok <<feel:warm|x>> <<mood:smug>>")
        assertTrue(p.text.contains("<<mood:smug>>"))
        assertEquals("Fine", FeelTag.stripStreaming("Fine <<fe"))
        assertEquals("Fine", FeelTag.stripStreaming("Fine <<feel:annoyed|you did it ag"))
    }

    @Test fun moodFadesAfterAFewHoursAndContentCountsAsNone() {
        val smug = MoodState(Feeling.SMUG, "x", now - 60_000)
        assertEquals(smug, MoodPrompt.current(smug, now))
        assertNull(MoodPrompt.current(smug.copy(sinceMs = now - MoodPrompt.FADE_MS - 1), now))
        assertNull(MoodPrompt.current(MoodState(Feeling.CONTENT, null, now), now))
        assertNull(MoodPrompt.current(null, now))
    }

    @Test fun promptSaysHerMoodWithoutTimestampsSoItStaysCacheable() {
        val state = MoodState(Feeling.ANNOYED, "he ignored my <<advice>>", now - 5 * 60_000)
        val a = MoodPrompt.guide(state, now)
        val b = MoodPrompt.guide(state, now + 30 * 60_000)
        assertEquals("same text while the mood holds", a, b)
        assertTrue(a.contains("annoyed"))
        assertFalse("her reason can't inject tags", a.contains("<<advice>>"))
        assertTrue(MoodPrompt.guide(null, now).contains("content (your usual)"))

        val prompt = AuraPrompt.system(AiIdentityConfig(), moodGuide = a)
        assertTrue(prompt.contains("Your mood carries"))
        assertFalse(AuraPrompt.system(AiIdentityConfig(), moodGuide = a, summaryGuide = "Summarize.").contains("Your mood carries"))
    }

    @Test fun keptMoodShowsOnHerBodyUnlessSomethingMoreImmediateIsHappening() {
        assertEquals(StaraiMood.SMUG, Mascot.moodFor(generating = false, moment = null, hour = 14, kept = StaraiMood.SMUG))
        assertEquals(StaraiMood.THINKING, Mascot.moodFor(generating = true, moment = null, hour = 14, kept = StaraiMood.SMUG))
        assertEquals(StaraiMood.HEART, Mascot.moodFor(generating = false, moment = StaraiMood.HEART, hour = 14, kept = StaraiMood.SMUG))
        assertEquals(StaraiMood.CONTENT, Mascot.moodFor(generating = false, moment = null, hour = 14))
    }
}
