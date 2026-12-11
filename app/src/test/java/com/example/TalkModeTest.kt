package com.example

import com.example.ai.AuraPrompt
import com.example.data.model.AiIdentityConfig
import com.example.voice.DriveMode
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
}
