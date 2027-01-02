package com.example

import com.example.ui.screens.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class GroupReactionsTest {
    private val source = RoomLine("Grok", "That is one way to park.", "Sam: Good enough.", "😂", 42L, true)
    private fun attach(history: List<RoomLine>, who: String, text: String) =
        requireNotNull(GroupReactions.attach(history, who, text))

    @Test fun peopleCanAgreeChangeOrRemoveIndependently() {
        val original = listOf(source)
        val both = attach(attach(original, "Star", "🙄"), "Nova", "😂")
        assertEquals(1, both.size)
        val grouped = GroupReactions.byEmoji(both.single())
        assertEquals(listOf("You", "Nova"), grouped["😂"])
        assertEquals(listOf("Star"), grouped["🙄"])
        val changed = attach(both, "Star", "💜")
        assertSame(changed, attach(changed, "Star", "💜"))
        assertEquals(mapOf("Star" to "💜", "Nova" to "😂"), changed.single().memberReactions)
        val mineRemoved = changed.single().copy(reaction = "")
        assertEquals(listOf("Nova"), GroupReactions.byEmoji(mineRemoved)["😂"])
        assertEquals(source, changed.single().copy(memberReactions = emptyMap()))
    }

    @Test fun onlyOneRealEmojiOnSomeoneElsesMessageBecomesAReaction() {
        val h = listOf(source)
        for (text in listOf("😂😂","Nice 😂","👀!","[[PASS]]","5","🏽","")) {
            assertNull(text,GroupReactions.attach(h, "Nova", text))
        }
        for (emoji in GroupReactions.picker + listOf("😐","👍🏾","🤣")) {
            assertEquals(emoji, attach(h, "Star", emoji).single().memberReactions["Star"])
        }
        assertNull(GroupReactions.attach(h, "Grok", "😂"))
        assertNull(GroupReactions.attach(h, "User", "😂"))
        assertNull(GroupReactions.attach(emptyList(), "Nova", "😂"))
    }

    @Test fun noReactionHistoryIsSentToProviders() {
        val old = listOf(source)
        val new = attach(old, "Star", "🙄")
        for (who in GroupMembers.all) {
            fun prompt(lines: List<RoomLine>) = GroupMembers.prompt(who, GroupMembers.all, lines, "")
            assertEquals(prompt(old), prompt(new))
        }
    }

    @Test fun latePickerCannotChangeAnotherMessage() {
        val lines = List(200) { source.copy(sentAt = it + 1L) }
        val end = lines.last()
        val moved = attach(lines.drop(1), "Star", "🙄") + source.copy(sentAt = 201L)
        assertEquals(198, GroupReactions.locate(moved, end))
        assertEquals(-1, GroupReactions.locate(moved, lines.first()))
        assertFalse(GroupReactions.sameHistory(lines, moved))
        assertTrue(GroupReactions.sameHistory(lines, attach(lines, "Nova", "👍")))
        assertFalse(GroupReactions.sameHistory(lines, lines.dropLast(1) + end.copy(quote = "")))
        assertFalse(GroupReactions.sameHistory(lines, lines.dropLast(1) + end.copy(words = "changed")))
        assertFalse(GroupReactions.sameHistory(lines, lines.dropLast(1) + end.copy(revisit = false)))
    }

    @Test fun sharedReactionsDoNotCancelDraftsOrSpendExtraSlots() = runBlocking {
        val first = RoomLine("User","Now that is a happy dog.",sentAt = 51L)
        var room = listOf(first)
        val ready = CompletableDeferred<Unit>()
        val out = withTimeout(3000) {
            OpenRoom.run(GroupMembers.all + "Star", GroupMembers.all, "Sam",
                snapshot = { room }, current = { GroupReactions.sameHistory(room,it) }, typing = {},
                ask = { who, _, _ ->
                    if (who == "Star") {
                        room = listOf(first.copy(reaction = "💜"))
                        "💜"
                    } else { ready.await(); "💜" }
                },
                post = { _, _ -> error("No extra bubble") }, pause = {},
                react = { who, words ->
                    room = attach(room, who, words)
                    ready.complete(Unit)
                    true
                })
        }
        assertEquals(2,out.attempts)
        assertEquals(0,out.posted)
        assertEquals(listOf("You","Star","Nova"),GroupReactions.byEmoji(room.single())["💜"])
    }

    @Test fun aReactionAndAConcurrentReplyLandOnTheCorrectLine() = runBlocking {
        var room = listOf(RoomLine("User","My dog made a friend."))
        val signal = CompletableDeferred<Unit>()
        val out = withTimeout(3000) {
            OpenRoom.run(GroupMembers.original, GroupMembers.original, "Sam",
                snapshot = { room }, current = { GroupReactions.sameHistory(room, it) }, typing = {},
                ask = { who, _, _ -> if(who == "Star") "💜" else { signal.await(); "What is his name?" } },
                post = { who, words -> room = room + RoomLine(who,words) }, pause = {},
                react = { who, words ->
                    val updated = GroupReactions.attach(room, who, words)
                    if(updated != null) { room = updated; signal.complete(Unit) }
                    updated != null
                })
        }
        assertEquals(2, out.attempts)
        assertEquals(1, out.posted)
        assertEquals(mapOf("Star" to "💜"), room.first().memberReactions)
        assertEquals("Nova", room.last().speaker)
        assertTrue(room.last().memberReactions.isEmpty())
    }

    @Test fun awayReactionStaysOnMessageAndEndsTheExchange() = runBlocking {
        var room = listOf(source)
        var calls = 0
        val count = SideConversation.play(
            Initiative(enabled = true, background = true, cap = 6, awayRequests = 6),
            GroupMembers.all, room, "Star", "Sam",
            current = { room == it }, reserve = { _, _ -> calls++; true },
            request = { _, _, _ -> "🙄" },
            publish = { _, _ -> error("No new message or new-message notification") },
            saveReaction = { room = it }, pause = {})
        assertEquals(1,calls)
        assertEquals(0,count)
        assertEquals("🙄",room.single().memberReactions["Star"])
    }
}
