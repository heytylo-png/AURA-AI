package com.example

import com.example.ui.screens.GroupTurns
import com.example.ui.screens.RoomLine
import org.junit.Assert.*
import org.junit.Test

class GroupTurnsTest {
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
}
