package com.example

import com.example.ui.screens.*
import org.junit.Assert.*
import org.junit.Test

class StickerTurnsTest {
    private val members = GroupMembers.all
    private fun post(name: String, text: String) = RoomLine(name, text)
    private val nova = post("Nova","Up top! *high five*")
    private val second = post("Star","*high five*")
    private val grab = post("Star","*steals the beret*")
    private fun last(vararg lines: RoomLine) = StickerTurns.timeline(lines.toList()).last()

    @Test fun onlyExactTrailingMemberGesturesBecomeStickers() {
        assertEquals("Up top!", last(nova)?.caption)
        assertEquals(StickerMove.FIVE, last(nova)?.move)
        assertEquals(StickerMove.HEART, last(post("Star","*SENDS A HEART* "))?.move)
        assertNull(last(nova.copy(speaker = "User")))
        assertNull(last(nova.copy(speaker = "Claude")))
        for (text in listOf("💜","high five","*high five*?","**high five**","plain*high five*",
                "ask about a *high five* tomorrow","*unregistered*","*high five* trailing"))
            assertNull(last(post("Nova",text)))
    }

    @Test fun onlyAdjacentDifferentMembersPairAndAThirdCanJoin() {
        assertEquals(StickerBeat(StickerMove.FIVE,"Star","Nova"),last(nova,second))
        assertNull(last(nova,nova)?.partner)
        assertNull(last(nova,second,post("Grok","*high five*"))?.partner)
        assertNull(last(nova,post("User","New topic."),second)?.partner)
        val trio = last(post("Grok","*takes a selfie*"),post("Star","*photobomb*"),post("Nova","*photobomb*"))
        assertEquals(StickerBeat(StickerMove.JOIN,"Nova","Star","Grok"),trio)
        assertNull(last(post("Grok","*photobomb*")))
    }

    @Test fun beretCannotBeDuplicatedOrTakenByItsOwner() {
        val pass = post("Grok","*steals the beret*")
        val back = post("Nova","*returns the beret*")
        assertNull(last(grab))
        assertNull(last(nova,nova.copy(words=grab.words)))
        assertEquals(StickerBeat(StickerMove.STEAL,"Grok","Star","Nova"),last(nova,grab,pass))
        assertEquals(StickerBeat(StickerMove.RETURN,"Nova","Grok","Star"),last(nova,grab,pass,back))
        assertNull(last(nova,grab,pass,grab))
        assertNull(last(nova,grab,post("User","hi"),back))
    }

    @Test fun repliesSurviveDuplicateFilteringButNeverBypassHumanQuestions() {
        val back = "*high five back*"
        assertTrue(GroupSocial.keep(back,true,second.words))
        assertTrue(StickerTurns.hint("Nova",listOf(second),members).contains(back))
        assertEquals("Star",last(second,post("Nova",back))?.partner)
        assertTrue(GroupTurns.waitForUser("What about you? *high five*"))
        assertFalse(GroupTurns.waitForUser("Ready, Nova? *high five*"))
        assertEquals("Star",last(nova,grab,post("Grok","*takes the beret*"))?.partner)
    }

    @Test fun ordinaryReactionsAndCatchesAreSeparate() {
        val first = post("Star","Hello! *sends a heart*")
        val reacted = requireNotNull(GroupReactions.attach(listOf(first),"Nova","💜")).single()
        assertEquals(last(first),last(reacted))
        val reply = post("Grok","*catches the heart*")
        assertEquals(StickerBeat(StickerMove.CATCH,"Grok","Star"),last(reacted,reply))
        assertNull(last(reply))
        assertNull(last(post("User","*sends a heart*"),reply))
    }

    @Test fun optedInCuesFitAndNeverDisplaceTheNewestText() {
        fun prompt(who:String, input:RoomLine, enabled:Boolean, poll:Boolean=false, voice:Boolean=false) =
            GroupMembers.prompt(who,members,listOf(input),"",stickers=enabled,poll=poll,voice=voice)
        for (name in members) {
            val last = post("User","This is hilarious!")
            assertFalse(prompt(name,last,false).contains("*high five*"))
            assertFalse(prompt(name,last,true,poll=true).contains("*high five*"))
            assertFalse(prompt(name,last,true,voice=true).contains("*high five*"))
            assertTrue(prompt(name,last,true).contains("*high five*"))
            val long = "x".repeat(346)
            val text = prompt(name,last.copy(words=long),true)
            assertTrue(text.length <= when(name) { "Star" -> 3200; "Grok" -> 3000; else -> 600 })
            assertTrue(text.contains(long))
        }
        assertTrue(StickerTurns.hint("Grok",listOf(nova,grab),members).contains("*takes the beret*"))
        assertTrue(StickerTurns.hint("Nova",listOf(nova,grab),members).contains("*returns the beret*"))
        assertFalse(StickerTurns.hint("Grok",listOf(nova),listOf("Star","Grok")).contains("*steals the beret*"))
    }

    @Test fun everySceneHasFiniteVisiblePosesAndTheHatChangesHands() {
        val actions = listOf(
            last(nova),last(nova,second),last(nova,grab),last(nova,grab,post("Grok",grab.words)),
            last(nova,grab,post("Nova","*returns the beret*")),last(nova,post("Grok","*head pat*")),
            last(post("Star","*sends a heart*"),post("Nova","*catches the heart*")),
            last(post("Grok","*takes a selfie*")),last(post("Grok","*takes a selfie*"),post("Star","*photobomb*"))
        ).map { requireNotNull(it) }
        for (beat in actions) for (i in 0..60) {
            val actors = mutableListOf<StickerMotion.Layer>()
            val props = mutableListOf<StickerMotion.Prop>()
            StickerMotion.frame(beat,i/60f,{actors.add(it)},{props.add(it)})
            assertEquals(listOfNotNull(beat.sender,beat.partner,beat.third).sorted(),actors.map { it.actor }.sorted())
            assertTrue(actors.all { it.row in 0..2 && it.scale > 0 && it.x in 0f..640f && it.feet.isFinite() })
            assertTrue(props.all { it.x.isFinite() && it.y.isFinite() && it.size >= 0f })
            if (i == 60 && beat.move == StickerMove.STEAL)
                assertEquals(actors.last().x,props.single { it.shape == "hat" }.x,.01f)
        }
    }
}
