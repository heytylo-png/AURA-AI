package com.example

import com.example.apartment.RecentScene
import com.example.apartment.RoomEvent
import com.example.voice.GroupHandoff
import com.example.ui.screens.GroupCallTurns
import com.example.voice.GroupSpeech
import com.example.voice.DriveListening
import org.junit.Assert.*
import org.junit.Test

class GroupHandoffTest {
    @Test fun voiceSelectionUsesOnlyAvailableChoices() {
        val list = listOf("a", "b", "c")
        val slots = listOf("Star","Nova","Grok").map { GroupSpeech.profile(it) }
        assertEquals(list, slots.map { GroupSpeech.pick(it, null, list) })
        assertEquals("c", GroupSpeech.pick(slots.first(), "c", list))
        assertEquals("a", GroupSpeech.pick(slots.last(), "removed", list.take(1)))
        assertNull(GroupSpeech.pick(slots.first(), null, emptyList()))
        assertEquals(3, slots.map { it.pitch }.distinct().size)
    }

    @Test fun groupVoiceHandoffIsBoundedAndEchoRequiresReview() {
        assertTrue(GroupCallTurns.listenAfter(true, 3, 1, true))
        assertTrue(GroupCallTurns.listenAfter(true, 3, 3, false))
        assertFalse(GroupCallTurns.listenAfter(true, 3, 1, false))
        assertFalse(GroupCallTurns.listenAfter(false, 3, 3, true))
        assertFalse(GroupCallTurns.listenAfter(true, 0, 4, true))
        assertTrue(GroupCallTurns.echo("The music box!", "Who moved the music box?"))
        assertFalse(GroupCallTurns.echo("It was me.", "Who moved the music box?"))
    }

    @Test fun invitationsRespectCallRoster() {
        val two = listOf("Star", "Nova")
        assertEquals("Nova", GroupCallTurns.next(two, "Star", "Grok, any ideas?"))
        assertEquals("Grok", GroupCallTurns.next(two + "Grok", "Star", "Grok, any ideas?"))
        assertEquals("Star", GroupCallTurns.next(two + "Grok", "Grok", "Okay"))
    }

    private val gate = GroupHandoff()

    @Test fun pauseTimerRequiresCurrentCompleteTurn() {
        fun ready(text: String = "blue", same: Boolean = true, partial: Boolean = false,
                  active: Boolean = true, muted: Boolean = false, push: Boolean = false) =
            DriveListening.canSubmit("blue", text, same, partial, active, muted, push)
        assertTrue(ready())
        assertFalse(ready("blue notebook"))
        assertFalse(ready(same = false))
        assertFalse(ready(partial = true))
        assertFalse(ready(active = false))
        assertFalse(ready(muted = true))
        assertFalse(ready(push = true))
    }

    @Test fun resultConsumedOnlyOnce() {
        val token = gate.open()
        assertTrue(gate.finish(token))
        assertFalse(gate.finish(token))
    }

    @Test fun stopAndReplacementInvalidateQueuedCallbacks() {
        val old = gate.open()
        gate.cancel()
        assertFalse(gate.finish(old))
        val stale = gate.open()
        val fresh = gate.open()
        assertFalse(gate.finish(stale))
        assertTrue(gate.finish(fresh))
    }

    @Test fun preserveBudget() {
        assertTrue(gate.canResume("green", .8f, 1, 3))
        assertFalse(gate.canResume("green", .8f, 3, 3))
        assertFalse(gate.canResume("green", .8f, 1, 0))
    }

    @Test fun uncertainOrClippedTextRequiresReview() {
        assertFalse(gate.canResume(" ", 1f, 1, 3))
        assertFalse(gate.canResume("green", null, 1, 3))
        assertFalse(gate.canResume("green", .69f, 1, 3))
        assertFalse(gate.canResume("x".repeat(401), 1f, 1, 3))
        assertTrue(gate.canResume("green", .70f, 1, 3))
    }

    @Test fun recentSceneOnlyAcceptsKnownEventsAndIsConsumedOnce() {
        val events = RecentScene()
        events.record("arbitrary user text", 0)
        assertNull(events.take(1))
        events.record("scene.music.start", 2)
        events.record("scene.music.stop", 3)
        assertEquals(RoomEvent.STOP, events.take(4))
        assertNull(events.take(5))
    }

    @Test fun oldSceneExpires() {
        val events = RecentScene()
        events.record("scene.music.start", 1)
        assertNull(events.take(300001))
    }
}
