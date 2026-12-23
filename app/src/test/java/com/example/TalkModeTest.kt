package com.example

import com.example.ai.AuraPrompt
import com.example.data.model.AiIdentityConfig
import com.example.voice.DriveMode
import com.example.voice.DriveListening
import com.example.voice.TalkPacing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Talk mode reuses the drive loop but tells Star the user is just talking, not driving. */
class TalkModeTest {
    @Test fun talkModeGetsTheTalkGuideNotTheDriveGuide() {
        val talk = AuraPrompt.system(AiIdentityConfig(), drive = true, talk = true)
        assertTrue(talk.contains("TALK MODE"))
        assertFalse(talk.contains("DRIVE MODE"))

        val drive = AuraPrompt.system(AiIdentityConfig(), drive = true)
        assertTrue(drive.contains("DRIVE MODE"))
        assertFalse(drive.contains("TALK MODE"))

        assertFalse("talk alone does nothing", AuraPrompt.system(AiIdentityConfig(), talk = true).contains("TALK MODE"))
    }

    @Test fun talkGuideHasNoRoadRulesAndKeepsProposalsWaiting() {
        assertFalse(DriveMode.TALK_GUIDE.contains("driving"))
        assertTrue(DriveMode.TALK_GUIDE.contains("waits until talk mode ends"))
        assertTrue(DriveMode.talkSummary("Starai", 2).contains("while you talked"))
        assertTrue(DriveMode.talkSessionTitle(0L).startsWith("Talk · "))
    }

    @Test fun homeTalkIsBriefAndPreservesTheUsersExpressionSetting() {
        val identity = AiIdentityConfig()
        val spoken = AuraPrompt.system(identity, homeTalk = true, expressions = true)
        assertTrue(spoken.contains(TalkPacing.HOME))
        assertTrue(spoken.contains(AuraPrompt.EXPRESSION_GUIDE))
        assertFalse(spoken.contains(DriveMode.TALK_GUIDE))
        assertFalse(spoken.contains(DriveMode.GUIDE))
        assertFalse(spoken.contains("Response style: " + identity.responseLength.label))
        assertFalse(AuraPrompt.system(identity, homeTalk = true).contains(AuraPrompt.EXPRESSION_GUIDE))
        val handsFree = AuraPrompt.system(identity, drive = true, talk = true, expressions = true)
        assertTrue(handsFree.contains(TalkPacing.HANDS_FREE))
        assertFalse(handsFree.contains(AuraPrompt.EXPRESSION_GUIDE))
    }

    @Test fun typedChatAndSummariesKeepTheirOwnStyle() {
        val identity = AiIdentityConfig()
        for (prompt in listOf(
            AuraPrompt.system(identity),
            AuraPrompt.system(identity, homeTalk = true, summaryGuide = "Make a summary"),
            AuraPrompt.system(identity, drive = true, homeTalk = true)
        )) {
            assertTrue(prompt.contains("Response style: " + identity.responseLength.label))
            assertFalse(prompt.contains(TalkPacing.HOME))
            assertFalse(prompt.contains(DriveMode.TALK_GUIDE))
        }
    }

    @Test fun aCompleteAnswerGetsTheSelectedPauseButFragmentsStillGetTime() {
        for (word in listOf("yeah", "Yes.", "Why?", "GO ON", "Sounds good!")) {
            assertEquals(1500L, DriveListening.graceMs(word, 1500L, talk = true))
            assertEquals(3000L, DriveListening.graceMs(word, 1500L))
        }
        for (fragment in listOf("I was", "yeah but", "okay,", "no...", "si je")) {
            assertEquals(3000L, DriveListening.graceMs(fragment, 1500L, talk = true))
        }
        assertEquals(1500L, DriveListening.graceMs("I was thinking", 1500L, talk = true))
        assertEquals(1000L, DriveListening.graceMs("yep", 10L, talk = true))
        assertEquals(3000L, DriveListening.graceMs("okay", 9999L, talk = true))
        assertEquals("yeah but wait", DriveListening.join("yeah", "but wait"))
    }
}
