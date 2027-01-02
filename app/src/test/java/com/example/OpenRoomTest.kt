package com.example

import com.example.ui.screens.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class OpenRoomTest {
    private class Room {
        val members = GroupMembers.all
        var history = listOf(RoomLine("User", "The cat has a new nickname"))
        val starts = mutableListOf<String>()
        val pairs = mutableListOf<List<String>>()
        var enabled = true
        var request: suspend (String, List<RoomLine>, Boolean) -> String = { _, _, _ -> "[[PASS]]" }
        suspend fun start(plan: List<String> = members + "Star") = OpenRoom.run(
            plan, members, "Sam", { history }, { enabled && history == it }, { pairs += it },
            { name, lines, optional -> starts += name; request(name, lines, optional) },
            { name, words -> history += RoomLine(name, words) }, now = { 0L }, pause = {})
    }

    @Test fun onlyPlainOptedInGroupTextCanOverlap() {
        fun allow(s:String = "That was wild",open:Boolean = true,on:Boolean = true,limit:Int = 4,
                  direct:Boolean = false,poll:Boolean = false) =
            OpenRoom.eligible(s,open,on,limit,direct,poll)
        assertTrue(allow())
        assertFalse(allow(open=false))
        assertFalse(allow(on=false))
        assertFalse(allow(limit=2))
        assertFalse(allow(direct=true))
        assertFalse(allow(poll=true))
        for (s in listOf("hey Nova","Grok, look","@Star","I meant @Nova","lol","", "😂"))
            assertFalse(s,allow(s))
    }

    @Test fun allSixOrderedPairsCanInterruptAndReconsider() = runBlocking {
        for (loser in GroupMembers.all) for (winner in GroupMembers.all.filter { it != loser }) {
            val r = Room()
            val other = r.members.first { it != winner && it != loser }
            val firstStarted = CompletableDeferred<Unit>()
            r.request = { who, lines, optional ->
                when {
                    who == loser && lines.size == 1 -> {
                        firstStarted.complete(Unit)
                        awaitCancellation()
                    }
                    who == winner -> { firstStarted.await(); "Look at the painting." }
                    who == loser -> {
                        assertEquals(winner,lines.last().speaker)
                        assertTrue(optional)
                        "I missed the blue boat."
                    }
                    else -> "💜"
                }
            }
            val result = withTimeout(3000) { r.start(listOf(loser,winner,other,loser)) }
            assertEquals(listOf(winner,loser,other),r.history.drop(1).map { it.speaker })
            assertEquals(4,result.attempts)
            assertEquals(3,result.posted)
            assertEquals(2,r.starts.count { it == loser })
            assertTrue(r.pairs.first().containsAll(listOf(loser,winner)))
        }
    }

    @Test fun lateOldDraftCannotBeCommittedAfterSiblingWins() = runBlocking {
        val r = Room()
        val release = CompletableDeferred<Unit>()
        r.request = { name, lines, _ ->
            if (name == "Star" && lines.size == 1) {
                try { awaitCancellation() } finally { withContext(NonCancellable) { release.complete(Unit) } }
            } else if (name == "Nova") "Hey, @Grok, which one?" else "😂"
        }
        val result = withTimeout(2500) { r.start() }
        assertTrue(release.isCompleted)
        assertEquals(listOf("Nova","Grok"),r.history.drop(1).map { it.speaker })
        assertEquals(3,result.attempts)
    }

    @Test fun simultaneousCompletionsExposeOnlyOneOldSnapshot() = runBlocking {
        val r = Room()
        r.request = { name, lines, _ -> if (lines.size == 1) "original from $name" else "[[PASS]]" }
        val report = r.start()
        assertEquals(1,report.posted)
        assertEquals(1,r.history.count { it.words.startsWith("original") })
        assertTrue(report.attempts<=4)
    }

    @Test fun newHumanMessageInvalidatesBothPendingReplies() = runBlocking {
        val r=Room()
        r.request = { name, _, _ ->
            if(name=="Star")r.history+=RoomLine("User","Wait.")
            "Outdated"
        }
        val report=r.start()
        assertEquals(0,report.posted)
        assertTrue(r.history.all { it.speaker=="User" })
    }

    @Test fun noRequestsAfterCancellationOrStop() = runBlocking {
        val r=Room()
        val ready=CompletableDeferred<Unit>()
        r.request={ _,_,_-> if (r.starts.size==2) ready.complete(Unit);awaitCancellation() }
        val parent=launch { r.start() }
        withTimeout(2500){ready.await()}
        parent.cancelAndJoin()
        assertEquals(2,r.starts.size)
        assertEquals(1,r.history.size)
    }

    @Test fun failureDoesNotPublishDetailsOrRetryGuest() = runBlocking {
        val r=Room()
        r.request={ name,_,_ -> if(name=="Star") throw java.io.IOException("private") else "Sam, what do you think?" }
        val result=r.start()
        assertEquals(setOf("Star"),result.skipped)
        assertEquals(1,r.starts.count { it=="Star" })
        assertEquals(1,result.posted)
        assertEquals(2,result.attempts)
        assertFalse(r.history.any { "private" in it.words })
    }

    @Test fun pureReactionOrSilenceDoesNotStartEndlessReplies() = runBlocking {
        for (reply in listOf("💜","[[PASS]]","😂","lol")) {
            val r=Room()
            r.request={ _,_,_->reply }
            val result=r.start()
            assertTrue(result.attempts<=4)
            assertEquals(if(reply=="[[PASS]]")0 else 1,result.posted)
        }
    }
}
