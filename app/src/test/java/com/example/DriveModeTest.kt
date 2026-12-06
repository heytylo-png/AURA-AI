package com.example

import com.example.ai.AuraPrompt
import com.example.data.model.ActionStatus
import com.example.data.model.ActionType
import com.example.data.model.AiIdentityConfig
import com.example.data.model.TaskActionEntity
import com.example.voice.DriveMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveModeTest {
    @Test
    fun promptHasTheDriveGuideOnlyWhileDriving() {
        val normal = AuraPrompt.system(AiIdentityConfig())
        val driving = AuraPrompt.system(AiIdentityConfig(), drive = true)
        assertFalse(normal.contains("DRIVE MODE"))
        assertTrue(driving.contains(DriveMode.GUIDE))
    }

    @Test
    fun noStickersWhileDriving() {
        val driving = AuraPrompt.system(AiIdentityConfig(), expressions = true, drive = true)
        assertFalse(driving.contains(AuraPrompt.EXPRESSION_GUIDE))
        assertTrue(AuraPrompt.system(AiIdentityConfig(), expressions = true).contains(AuraPrompt.EXPRESSION_GUIDE))
    }

    @Test
    fun guideKeepsThePersonalityAndHoldsProposals() {
        val g = DriveMode.GUIDE
        assertTrue(g.contains("personality exactly as it is"))
        assertTrue(g.contains("waits until the drive ends"))
        assertTrue(g.contains("No markdown"))
    }

    @Test
    fun onlyUndecidedSuggestionsAreCounted() {
        fun action(status: ActionStatus) = TaskActionEntity(
            title = "t", description = "d", actionType = ActionType.values().first(), reasoning = "r", status = status
        )
        val list = listOf(action(ActionStatus.PROPOSED), action(ActionStatus.PROPOSED)) +
            ActionStatus.values().filter { it != ActionStatus.PROPOSED }.map { action(it) }
        assertEquals(2, DriveMode.waiting(list).size)
    }

    @Test
    fun summaryReadsNaturally() {
        assertEquals("Starai suggested one thing while you drove. Nothing changes until you approve.", DriveMode.summary("Starai", 1))
        assertTrue(DriveMode.summary("Starai", 3).startsWith("Starai suggested 3 things"))
        assertTrue(DriveMode.sessionTitle(0L).startsWith("Drive · "))
    }

    @Test
    fun slowerButNotTooSlow() {
        assertTrue(DriveMode.SPEED_FACTOR in 0.8f..0.95f)
        assertEquals(3, DriveMode.MAX_MISSES)
    }
}
