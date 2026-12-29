package com.example

import com.example.ui.screens.GroupTurns
import com.example.ui.screens.GroupMembers
import com.example.ui.screens.RoomLine
import org.junit.Assert.*
import org.junit.Test
import com.example.ui.screens.GrokUnavailable
import kotlinx.coroutines.runBlocking

class GroupTurnsTest {
    @Test fun guestFailureKeepsScheduledRepliesWithoutRetry() = runBlocking {
        val calls = mutableListOf<String>()
        val warning = GroupTurns.runRound(listOf("Grok", "Star", "Nova", "Grok")) { _, name ->
            calls.add(name)
            if (name == "Grok") throw GrokUnavailable("Check credits.")
            false
        }
        assertEquals(listOf("Grok", "Star", "Nova"), calls)
        assertEquals("Grok skipped. Check credits.", warning)
    }

    @Test fun failedMentionDoesNotInviteOtherMembers() = runBlocking {
        val plan = GroupTurns.plan("@Grok hello", null, 4, false, GroupMembers.all)
        val warning = GroupTurns.runRound(plan) { _, name ->
            assertEquals("Grok", name)
            throw GrokUnavailable("Timed out.")
        }
        assertTrue(warning.contains("Timed out."))
    }

    @Test fun yieldAndCancellationStillStopTheRound() = runBlocking {
        val calls = mutableListOf<String>()
        assertEquals("", GroupTurns.runRound(GroupMembers.all) { _, name -> calls.add(name); true })
        assertEquals(listOf("Star"), calls)
        try {
            GroupTurns.runRound(listOf("Grok", "Nova")) { _, _ -> throw kotlinx.coroutines.CancellationException() }
            fail("Cancellation swallowed")
        } catch (_: kotlinx.coroutines.CancellationException) { }
    }

    @Test fun singleMentionOverridesRoundAndCase() {
        assertEquals(listOf("Nova"), GroupTurns.plan("Hey @NOVA!", "Nova", 4, false))
        assertEquals(listOf("Star"), GroupTurns.plan("@starai what?", "Star", 2, false))
        assertEquals(listOf("Star"), GroupTurns.plan("@star @Star", "Star", 4, false))
    }
    @Test fun mentionsRespectBoundariesAndOrder() {
        assertTrue(GroupTurns.addressed("mail@star.com @noval @starlight").isEmpty())
        assertEquals(listOf("Nova", "Star"), GroupTurns.plan("@Nova and @Star", null, 2, false))
    }
    @Test fun boundRoundsAndGiveOtherSpeakerAChance() {
        assertEquals(listOf("Nova"), GroupTurns.plan("", "Star", 1, false))
        assertEquals(4, GroupTurns.plan("", null, 900, false).size)
        assertEquals(listOf("Star","Nova"), GroupTurns.plan("@Nova", "Star", 2, true))
    }
    @Test fun voiceCuesAndDirectQuestionsYieldTheFloor() {
        assertEquals(listOf("Nova", "Star"), GroupTurns.plan("Hey Nova, what happened?", null, 2, false))
        assertTrue(GroupTurns.waitForUser("What do you think?"))
        assertFalse(GroupTurns.waitForUser("Nova, what do you think?"))
        assertFalse(GroupTurns.waitForUser("What about you, @Star?"))
    }
    @Test fun ideasCanInviteAnotherSpeaker() {
        assertTrue(GroupTurns.ideas(RoomLine("Star", "Hi")).first().startsWith("@Nova"))
    }

    @Test fun optionalGuestRespectsMentionsAndBudget() {
        assertTrue(GroupTurns.plan("@Claude", null, 2, false, GroupMembers.all).isEmpty())
        assertTrue(GroupTurns.plan("Hi", null, 2, false, listOf("Star")).isEmpty())
        assertTrue(GroupTurns.plan("@Grok", null, 2, false).isEmpty())
        assertEquals(listOf("Grok"), GroupTurns.plan("@grok hi", null, 4, false, GroupMembers.all))
        assertEquals(listOf("Star", "Nova"), GroupTurns.plan("", null, 2, false, GroupMembers.all))
        assertEquals(listOf("Grok", "Star"), GroupTurns.plan("", "Nova", 2, false, GroupMembers.all))
        assertEquals(listOf("Grok","Nova"), GroupTurns.plan("", null, 2, false, listOf("Nova","Grok"), "Grok"))
        assertTrue(GroupTurns.plan("", null, 2, true, listOf("Nova","Grok")).isEmpty())
    }

    @Test fun quoteAndNoteGoToPromptButReactionDoesNot() {
        val line = RoomLine("User", "Why?", "Star: Outside", "⭐")
        val prompt = GroupMembers.prompt("Nova", GroupMembers.all, listOf(line), "music box")
        assertTrue(prompt.contains("Star: Outside"))
        assertTrue(prompt.contains("music box"))
        assertFalse(prompt.contains("⭐"))
        assertFalse(GroupMembers.prompt("Star", GroupMembers.all, listOf(line), "").contains("music box"))
    }

    @Test fun boundedNovaPromptKeepsNewestText() {
        val lines = List(200) { RoomLine("User", "x".repeat(370), "q".repeat(84)) }
        val prompt = GroupMembers.prompt("Nova", GroupMembers.all, lines, "a".repeat(120))
        assertTrue(prompt.length <= 600)
        assertTrue(prompt.contains(lines.last().words))
    }

    @Test fun pacingIsBoundedAndDifferentPerMember() {
        assertEquals(3, GroupMembers.all.map { GroupMembers.pause(it, 10) }.distinct().size)
        assertTrue(GroupMembers.pause("Grok", 1000) < 1000L)
    }
}
