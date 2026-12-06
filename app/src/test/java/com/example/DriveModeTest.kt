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

class DriveSessionTest {
    @Test
    fun aDriveContinuesTheOpenChatOrTheLastDriveChat() = kotlinx.coroutines.runBlocking {
        val alive = setOf(7L)
        assertEquals(3L, DriveMode.sessionToContinue(open = 3L, lastDrive = 7L) { it in alive })
        assertEquals(7L, DriveMode.sessionToContinue(open = null, lastDrive = 7L) { it in alive })
        // The last drive's chat was deleted, or there never was one: a new chat is made.
        assertEquals(null, DriveMode.sessionToContinue(open = null, lastDrive = 9L) { it in alive })
        assertEquals(null, DriveMode.sessionToContinue(open = null, lastDrive = null) { it in alive })
    }

    @Test
    fun onlySuggestionsFromThisDriveAreCounted() {
        fun msg(at: Long, action: Long?) = com.example.data.model.ChatMessageEntity(
            sessionId = 1, sender = com.example.data.model.Sender.AI, text = "t", timestamp = at, proposedActionId = action
        )
        val messages = listOf(msg(100, 1), msg(200, null), msg(300, 2), msg(400, 2), msg(500, 3))
        assertEquals(listOf(2L, 3L), DriveMode.actionIdsSince(messages, since = 250))
    }
}

class DriveListeningTest {
    @Test
    fun shortPausesAreJoinedIntoOneMessage() {
        var buffer = ""
        buffer = com.example.voice.DriveListening.join(buffer, " I said ")
        buffer = com.example.voice.DriveListening.join(buffer, "we should leave at six")
        assertEquals("I said we should leave at six", buffer)
        assertEquals("one", com.example.voice.DriveListening.join("", "one"))
    }

    @Test
    fun oneOrTwoWordsWaitTwiceAsLong() {
        val l = com.example.voice.DriveListening
        assertEquals(3000L, l.graceMs("looks like", 1500))
        assertEquals(1500L, l.graceMs("looks like rain later", 1500))
        // The setting is kept within its range.
        assertEquals(l.MAX_SILENCE_MS, l.graceMs("a b c", 60_000))
        assertEquals(l.MIN_SILENCE_MS, l.graceMs("a b c", 10))
        assertEquals(0, l.words("   "))
    }
}
