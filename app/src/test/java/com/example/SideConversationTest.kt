package com.example

import com.example.ui.screens.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SideConversationTest {
    private val config = Initiative(enabled = true, background = true, cap = 6, awayRequests = 6)
    private val members = GroupMembers.all
    private val initial = listOf(RoomLine("User", "Who gets to name the dog", sentAt = 1L),
        RoomLine("Grok", "I have a short list.", sentAt = 2L))
    private val script = listOf("Nova, which name is winning?", "The Captain.", "He looks more like a Lieutenant.",
        "Grok, how many spots does he have?", "At least eight.", "That's a promotion.")

    private inner class Run(val cfg: Initiative = config) {
        var history = initial
        var used = 0
        var waiting = false
        var hour = 13
        var away = true
        var clock = 1234L
        val calls = mutableListOf<String>()
        val posted = mutableListOf<RoomLine>()
        var answer: suspend (Int) -> String = { script[it] }
        var afterWait: (Long) -> Unit = {}
        suspend fun play() = SideConversation.play(cfg, members, history, "Star", "Sam",
            current = { away && it == history && !cfg.quiet(hour) },
            reserve = { _, index ->
                cfg.canSpendAway(hour, used, waiting, index).also { if (it) { used++; waiting = true } }
            },
            request = { name, lines, first ->
                assertEquals(history, lines)
                assertEquals(calls.isEmpty(), first)
                assertNotEquals(lines.last().speaker, name)
                assertTrue(name in members)
                calls += name
                answer(calls.lastIndex)
            },
            publish = { line, lines ->
                assertEquals((history + line).takeLast(200), lines)
                posted += line
                history = lines
            }, time = { clock }, tie = { 0 }, pause = { clock += it; afterWait(it) })
    }

    @Test fun defaultsAndUnknownValuesNeverBuyExtraTurns() = runBlocking {
        for (amount in listOf(0, 1, 2, 5, 1000, -1)) {
            val r = Run(config.copy(awayRequests = amount))
            assertEquals(1, r.play())
            assertEquals(1, r.used)
        }
        assertEquals(1, Initiative(enabled = true, background = true, exchanges = true).awayTurns)
    }

    @Test fun fullConversationUsesLatestContextAndDoesNotRestart() = runBlocking {
        val r = Run()
        assertEquals(6, r.play())
        assertEquals(6, r.used)
        assertEquals(script, r.posted.map { it.words })
        assertEquals(members.toSet(), r.calls.toSet())
        assertTrue(r.posted.zipWithNext().all { (a,b) -> b.sentAt > a.sentAt })
        assertTrue(r.waiting)
        r.used = 0
        assertEquals(0, r.play())
        assertEquals(6, r.calls.size)
    }

    @Test fun turnsCannotSilentlySpendBeyondEitherLimit() = runBlocking {
        for (limit in listOf(1,3,6)) for (cap in listOf(1,3,6)) for (spent in 0..cap) {
            val r = Run(config.copy(cap = cap, awayRequests = limit))
            r.used = spent
            assertEquals(minOf(limit, cap - spent), r.play())
            assertEquals(spent + r.calls.size, r.used)
        }
    }

    @Test fun allNamedHandoffsAndNoAbsentTarget() {
        for (from in members) for (to in members) {
            val line = RoomLine(from, "@$to got a second?")
            assertEquals(if (from == to) null else to,
                SideConversation.next(members, listOf(line), listOf(from), "Sam") { 0 })
        }
        assertNull(SideConversation.next(listOf("Star","Nova"), listOf(RoomLine("Star","@Grok you?")),
            listOf("Star"), "Sam") { 0 })
    }

    @Test fun configurationAndQuietHoursGuardEveryAttempt() = runBlocking {
        for (cfg in listOf(config.copy(enabled = false), config.copy(background = false))) {
            val r = Run(cfg)
            assertEquals(0, r.play())
            assertEquals(0, r.used)
        }
        val quiet = Run()
        quiet.hour = 23
        assertEquals(0, quiet.play())
        val atNight = Run()
        atNight.answer = { atNight.hour = 22; "Too late" }
        assertEquals(0, atNight.play())
        assertEquals(1, atNight.used)
        val beforeNext = Run()
        beforeNext.afterWait = { if (beforeNext.posted.isNotEmpty()) beforeNext.hour = 22 }
        assertEquals(1, beforeNext.play())
        assertEquals(1, beforeNext.used)
    }

    @Test fun returningDuringProviderOrTypingDiscardsOnlyPendingReply() = runBlocking {
        for (step in 0..5) {
            val r = Run()
            r.answer = { if (it == step) r.away = false; script[it] }
            assertEquals(step, r.play())
            assertEquals(step+1, r.used)
            assertEquals(script.take(step),r.posted.map { it.words })
            val t = Run()
            t.afterWait = { if (t.calls.size == step+1) t.away = false }
            assertEquals(step, t.play())
            assertEquals(step+1, t.used)
        }
    }

    @Test fun newerUserMessageSupersedesLateAnswer() = runBlocking {
        val r = Run()
        r.answer = {
            if (it == 1) r.history += RoomLine("User", "I'm back")
            script[it]
        }
        assertEquals(1, r.play())
        assertEquals("I'm back",r.history.last().words)
        assertEquals(2,r.used)
    }

    @Test fun canceledSlowProviderDoesNotLeakOldDraft() = runBlocking {
        val r = Run()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        r.answer = {
            entered.complete(Unit)
            withContext(NonCancellable) { release.await() }
            "Old idea"
        }
        val task = launch { r.play() }
        entered.await()
        task.cancel()
        release.complete(Unit)
        task.join()
        assertTrue(task.isCancelled)
        assertEquals(1,r.used)
        assertTrue(r.posted.isEmpty())
    }

    @Test fun passesFillerAndParrotsStaySilent() = runBlocking {
        for (response in listOf("[[PASS]]", "Nova: [[pass]].", "Exactly!", script.first(), "   ")) {
            val r = Run()
            r.answer = { if (it == 0) script.first() else response }
            assertEquals(response,1,r.play())
            assertEquals(2,r.used)
        }
        val first = Run()
        first.answer = { "[[PASS]]" }
        assertEquals(0,first.play())
        assertEquals(1,first.used)
    }

    @Test fun aSingleEmojiOrQuestionCanEndTheConversation() = runBlocking {
        for (response in listOf("💜", "😂😂", "got it", "Sam, are you in?", "Anyone awake?", "lol")) {
            val r = Run()
            r.answer = { response }
            assertEquals(response,1,r.play())
            assertEquals(1,r.used)
        }
    }

    @Test fun noRetryAfterFailureAndNoInternalDetailsInChat() = runBlocking {
        val r = Run()
        r.answer = { if (it == 2) throw java.io.IOException("not public");script[it] }
        assertEquals(2,r.play())
        assertEquals(3,r.used)
        assertEquals(script.take(2),r.posted.map { it.words })
    }

    @Test fun fullThreadOnlyKeepsTheMostRecentTwoHundredLines() = runBlocking {
        val r = Run()
        r.history = List(198) { RoomLine("Star",it.toString()) } + initial
        assertEquals(6,r.play())
        assertEquals(200,r.history.size)
        assertEquals(script,r.history.takeLast(6).map { it.words })
    }

    @Test fun shortReactionIsFastAndNetworkTimeIsNeverChargedTwice() {
        for (name in members) {
            val short = SideConversation.typingLeft(name, "Hey.",0)
            val long = SideConversation.typingLeft(name, "I have a theory about that photo.",0)
            assertTrue(SideConversation.typingLeft(name,"😂",0)<short)
            assertTrue(short<long)
            assertEquals(long-400, SideConversation.typingLeft(name, "I have a theory about that photo.",400))
            assertEquals(0L,SideConversation.typingLeft(name,"a".repeat(2000),5000))
        }
    }

    @Test fun sidePromptIsBoundedAndAllowsPassingWithoutRewritingNormalChat() {
        for (name in members) for (first in listOf(true,false)) {
            val source = initial + RoomLine("Star","x".repeat(4000))
            val prompt = GroupMembers.prompt(name,members,source,"",initiate=first,optional=!first,sideChat=true)
            assertTrue(prompt.contains("[[PASS]]"))
            assertTrue(prompt.length <= when(name) { "Nova" -> 600; "Grok" -> 3000; else -> 3200 })
            assertFalse(GroupMembers.prompt(name,members,initial,"").contains("absent human"))
        }
    }
}
