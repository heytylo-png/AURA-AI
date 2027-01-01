package com.example

import com.example.ui.screens.Initiative
import com.example.ui.screens.InitiativeTimer
import com.example.ui.screens.GroupPerspectives
import com.example.ui.screens.GroupTiming
import com.example.ui.screens.GroupRecall
import com.example.ui.screens.GroupSocial
import com.example.ui.screens.GroupParticipation
import com.example.ui.screens.GroupTurns
import com.example.ui.screens.GroupMembers
import com.example.ui.screens.RoomLine
import org.junit.Assert.*
import com.example.ui.screens.JournalKind
import com.example.ui.screens.JournalUpdates
import com.example.ui.screens.JournalEntry
import org.junit.Test
import com.example.ui.screens.GrokUnavailable
import kotlinx.coroutines.runBlocking

class GroupTurnsTest {
    @Test fun providerErrorsKeepScheduledTurnsAndNeverLeakRawDetails() = runBlocking {
        val calls = mutableListOf<String>()
        val warning = GroupTurns.runRound(listOf("Grok", "Star", "Nova", "Star")) { _, name ->
            calls += name
            GroupTurns.request { if (name == "Star") error("private provider body") else "ok" }
            false
        }
        assertEquals(listOf("Grok", "Star", "Nova"), calls)
        assertEquals("Star skipped. Couldn’t get a reply.", warning)
        val single = GroupTurns.runRound(listOf("Nova")) { _, _ ->
            GroupTurns.request { throw java.net.SocketTimeoutException() }
            false
        }
        assertEquals("Nova skipped. Request timed out.", single)
        try {
            GroupTurns.request { throw kotlinx.coroutines.CancellationException() }
            fail("Cancellation swallowed")
        } catch (_: kotlinx.coroutines.CancellationException) { }
    }

    @Test fun explicitTopicSwitchLeavesEarlierBanterOutOfThisExchange() {
        val lines = listOf(RoomLine("Nova", "Another clipboard joke."),
            RoomLine("User", "Disagreements aside, what is for dinner?"), RoomLine("Grok", "Soup."))
        val prompt = GroupMembers.prompt("Star", GroupMembers.all, lines, "")
        assertFalse(prompt.contains("clipboard"))
        assertTrue(prompt.contains("dinner?"))
        assertTrue(prompt.contains("Soup."))
    }

    @Test fun backgroundRequiresOptInFreshHumanAndAvailableSharedBudget() {
        val now = 100_000_000L
        val lines = listOf(RoomLine("User", "We finished the sketch", sentAt = now - 1000),
            RoomLine("Star", "Looks good."))
        val on = Initiative(enabled = true, background = true)
        fun first(config: Initiative = on, at: Long = now, waiting: Boolean = false, used: Int = 0) =
            config.backgroundOpener(GroupMembers.original, lines, "", at, waiting, used)
        assertEquals("Nova", first())
        assertNull(first(on.copy(background = false)))
        assertNull(first(on.copy(enabled = false)))
        assertNull(first(at = now + 86_400_000L))
        assertNull(first(waiting = true))
        assertNull(first(used = on.cap))
        assertNull(on.backgroundOpener(GroupMembers.original, lines.drop(1), "", now, false, 0))
    }

    @Test fun backgroundDefersAcrossMidnightAndRechecksQuietHours() {
        val now = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(2027, 0, 1, 21, 59)
        }
        val on = Initiative(enabled = true, background = true)
        assertEquals(606 * 60_000L, on.backgroundDelay(now))
        assertEquals(5 * 60_000L, on.copy(from = 8).backgroundDelay(now))
        assertFalse(on.allowed(23, 0, false, false))
        assertTrue(on.allowed(8, 0, false, false))
    }

    @Test fun reactionsCanEndCasualTurnsWithoutSuppressingQuestionsOrPolls() {
        val team = GroupMembers.all
        fun round(text: String) = GroupParticipation.choose(text, team, true, false)
        assertTrue(round("I finally got it working").stopAfter("No way 💀", "", 1))
        assertFalse(round("What do you 3 think?").stopAfter("No way 💀", "", 1))
        assertFalse(GroupSocial.quickReaction("No way, what happened?"))
        assertFalse(GroupSocial.keep("Yeah, exactly!", true, "That worked."))
        assertTrue(GroupSocial.keep("Yeah, exactly!", false, "That worked."))
        assertTrue(GroupSocial.keep("I agree about the timing.", true, "That worked."))
    }

    @Test fun textRhythmHonorsVoiceMoodAndAvailableContext() {
        fun prompt(s: String, voice: Boolean = false, memory: List<String> = emptyList()) =
            GroupMembers.prompt("Star", GroupMembers.all, listOf(RoomLine("User", s)), "", voice = voice, memories = memory)
        assertTrue(prompt("What do you think?").contains("No forced consensus"))
        assertFalse(prompt("What do you think?", true).contains("No forced consensus"))
        assertFalse(prompt("I had a rough day lol").contains("Clipped"))
        assertFalse(prompt("New sketch").contains("one saved detail"))
        assertTrue(prompt("New sketch", memory = listOf("The sketch used blue.")).contains("one saved detail"))
        val lines = listOf(RoomLine("Star", "Umbrella"), RoomLine("Nova", "The umbrella!"),
            RoomLine("User", "Still raining"), RoomLine("Star", "Yep."))
        assertTrue(GroupMembers.prompt("Grok", GroupMembers.all, lines, "", optional = true).contains("follow one detail"))
        assertEquals(3, GroupMembers.all.map { GroupPerspectives.texting(it, lines, false, false) }.distinct().size)
    }

    @Test fun reviewMatchesOneSpeakerAndPreservesEarlierView() {
        fun statement(who: String, words: String) =
            GroupPerspectives.suggest(RoomLine(who, words), GroupMembers.all)!!.text
        for (who in listOf("User", "Nova")) {
            val old = JournalEntry(statement(who, "My favorite food is soup."))
            val draft = statement(who, "My favorite food is rice.")
            assertEquals(JournalKind.PREFERENCE, JournalKind.suggest(draft))
            val other = JournalEntry(statement("Star", "My favorite food is pasta."))
            val items = listOf(old, other)
            assertEquals(old, JournalUpdates.related(items, draft))
            assertNull(JournalUpdates.related(items, statement(who, "My favorite song is Rain.")))
            assertNull(JournalUpdates.related(items + old.copy(text = old.text + "!"), draft))
            val result = JournalUpdates.save(items, draft, 100L, old)
            assertEquals(listOf(JournalEntry(draft, JournalKind.PREFERENCE, 100L), old.copy(paused = true), other), result)
            assertNull(JournalUpdates.related(result, draft))
            assertEquals(JournalKind.PREFERENCE, JournalKind.suggest(statement(who, "I now prefer rice.")))
        }
    }

    @Test fun insideJokesRestUntilRequestedOrRecentTurnsMoveOn() {
        val joke = JournalEntry("Our inside joke is the umbrella.", JournalKind.JOKE)
        val items = listOf(joke, JournalEntry("Rain"), JournalEntry("Hidden", paused = true))
        val lines = listOf(RoomLine("Nova", "An umbrella!"), RoomLine("Star", "Which umbrella?"))
        assertEquals(listOf("Rain"), GroupRecall.active(items, lines))
        assertEquals(listOf(joke.text, "Rain"), GroupRecall.active(items, lines + RoomLine("User", "umbrella?")))
        assertEquals(listOf(joke.text, "Rain"), GroupRecall.active(items, lines + List(10) { RoomLine("Star", "Hi") }))
    }

    @Test fun numericGroupQuestionsGiveEveryoneOneTurnAndCoolRepeatedJokes() {
        val plan = listOf("Grok", "Star", "Nova", "Grok")
        for (s in listOf("whats something you 3 disagree on?", "what do u 3 prefer", "whats new with all 3 of you")) {
            val round = GroupParticipation.choose(s, plan, true, false)
            assertTrue(round.poll)
            assertEquals(plan.distinct(), round.order)
        }
        val old = listOf(RoomLine("Star", "The clipboard."), RoomLine("Nova", "Which clipboard?"))
        val lines = old + RoomLine("User", "What do you 3 disagree on?")
        assertTrue(GroupMembers.prompt("Star", GroupMembers.all, lines, "", poll = true).contains("Leave old jokes"))
        assertFalse(GroupRecall.repeatedTopic(old + RoomLine("User", "What about the clipboard?")))
    }

    @Test fun emojiHintsAreSparseAndTextOnly() {
        val lines = listOf(RoomLine("User", "haha"))
        for (name in GroupMembers.all) {
            assertTrue(GroupMembers.prompt(name, GroupMembers.all, lines, "").contains("Use one emoji"))
            assertFalse(GroupMembers.prompt(name, GroupMembers.all, lines, "", voice = true).contains("Use one emoji"))
        }
        assertEquals("", GroupPerspectives.emojiCue("Nova", lines + RoomLine("Star", "Really 🙄")))
        for (s in listOf("rough day lol", "haha no emojis", "What time is it?"))
            assertEquals("", GroupPerspectives.emojiCue("Star", listOf(RoomLine("User", s))))
    }

    @Test fun distinctVoicesFollowTheHumanAcrossChatAndCalls() {
        for (message in listOf("Hello", "haha", "Critique my draft", "I had a rough day lol", "Favorite foods?")) {
            val lines = listOf(RoomLine("User", message), RoomLine("Grok", "haha"))
            val styles = GroupMembers.all.map { GroupPerspectives.voice(it, lines) }
            assertEquals(3, styles.distinct().size)
            for ((i, name) in GroupMembers.all.withIndex()) {
                for (voice in listOf(false, true)) {
                    val p = GroupMembers.prompt(name, GroupMembers.all, lines, "", voice = voice)
                    assertTrue(p.contains(styles[i]))
                    assertTrue(p.contains(message))
                }
            }
        }
        val serious = RoomLine("User", "I had a rough day lol")
        assertTrue(GroupPerspectives.voice("Star", listOf(serious)).contains("Skip sarcasm"))
        assertFalse(GroupPerspectives.voice("Star", listOf(serious, RoomLine("User", "haha"))).contains("Skip sarcasm"))
    }

    @Test fun personalPreferencesStayAttributedAndTopicBound() {
        val lines = listOf(RoomLine("User", "What are your favorite foods?"))
        val idea = GroupPerspectives.suggest(RoomLine("Nova", "My favorite food is soup."), GroupMembers.all)!!
        assertEquals("Nova", idea.scope)
        val recalled = GroupRecall.select("Nova", lines) {
            if (it == "Nova") listOf("Nova’s view: My favorite movie is Up.", idea.text)
            else listOf("Human: My favorite food is rice.")
        }
        assertEquals(listOf(idea.text, "Human: My favorite food is rice."), recalled)
        val prompt = GroupMembers.prompt("Nova", GroupMembers.all, lines, "", "Alex", memories = recalled)
        assertTrue(prompt.contains("Your prior view (background only): Nova’s view:"))
        assertTrue(prompt.contains("Alex: My favorite food is rice."))
        assertFalse(GroupMembers.prompt("Nova", GroupMembers.all, lines, "", voice = true, memories = recalled).contains("soup"))
    }

    @Test fun longNameAndStyleLeaveRoomForFullHumanTurn() {
        val words = "x".repeat(370)
        for (name in GroupMembers.all) {
            val p = GroupMembers.prompt(name, GroupMembers.all, listOf(RoomLine("User", words)), "", "A".repeat(24), voice = true)
            assertTrue(p.length <= 600)
            assertTrue(p.endsWith(words))
        }
    }

    @Test fun idleTimeSurvivesFrequentPausesAndRestoration() = runBlocking {
        val timer = InitiativeTimer(120_000)
        var now = 0L
        repeat(80) {
            try {
                timer.tick({ now }) {
                    now += 250
                    throw kotlinx.coroutines.CancellationException()
                }
                fail("Pause swallowed")
            } catch (_: kotlinx.coroutines.CancellationException) {
                now += 60_000
            }
        }
        assertEquals("1:40", timer.label())
        val restored = InitiativeTimer(120_000, timer.remaining)
        repeat(100) { restored.tick({ now }) { now += it } }
        assertEquals(0L, restored.remaining)
        restored.reset()
        assertEquals("2:00", restored.label())
    }

    @Test fun incomingMessageWinsOverThePreviousTimerTick() = runBlocking {
        val timer = InitiativeTimer(120_000)
        var now = 0L
        timer.tick({ now }) { now += it }
        timer.tick({ now }) { now += 500; timer.reset() }
        assertEquals(120_000L, timer.remaining)
        timer.tick({ now }) { now += 100_000 }
        assertEquals(119_000L, timer.remaining)
        val tail = InitiativeTimer(120_000, 350L)
        tail.tick({ now }) { assertEquals(350L, it); now += 500 }
        assertEquals(0L, tail.remaining)
    }

    @Test fun everyoneAnswersWithinTheSelectedLimit() {
        val text = "what's you guys favorite foods?"
        for (limit in 1..4) {
            val plan = GroupTurns.plan(text, "Nova", limit, false, GroupMembers.all)
            val round = GroupParticipation.choose(text, plan, true, false)
            assertTrue(round.poll)
            assertEquals(plan.distinct(), round.order)
            assertFalse(round.stopAfter("What about you?", "Alex", 1))
            assertFalse(round.stopAfter("Thanks!", "Alex", 2))
        }
        val lines = listOf(RoomLine("User", text), RoomLine("Grok", "Cold pizza."))
        val prompt = GroupMembers.prompt("Nova", GroupMembers.all, lines, "", "Alex", poll = true)
        assertTrue(prompt.contains("Alex: $text"))
        assertTrue(prompt.contains("group question yourself"))
        assertFalse(prompt.contains("[[PASS]]"))
    }

    @Test fun participationHonorsTargetsAndDoesNotExpandThePlan() {
        val plan = listOf("Nova", "Star", "Grok")
        fun order(s: String, open: Boolean = true, target: Boolean = false) =
            GroupParticipation.choose(s, plan, open, target).order
        assertEquals("Star", order("How is the artwork?").first())
        assertEquals("Grok", order("How is combat balance?").first())
        assertEquals(plan, order("How is combat balance?", open = false))
        assertEquals(plan, order("How is combat balance?", target = true))
        assertEquals(plan, order("@Nova how is combat balance?"))
        assertEquals(plan, order("Nova, how is combat balance?"))
        assertEquals(plan, order("hi"))
        assertEquals(listOf("Nova"), GroupParticipation.choose("combat", listOf("Nova"), true, false).order)
    }

    @Test fun shortUpdatesLeaveSpaceUnlessInvited() {
        val round = GroupParticipation.choose("I finally finished it", GroupMembers.all, true, false)
        assertFalse(round.stopAfter("Nice work.", "", 1))
        assertTrue(round.stopAfter("Nice work.", "", 2))
        assertFalse(round.stopAfter("Over to Grok", "", 2))
        assertTrue(round.stopAfter("What about you?", "", 1))
    }

    @Test fun casualClosingsDoNotTriggerAFullRound() {
        for (line in listOf("Ok nice", "LMAO", "😂🤣", "Hahaha!", "Yea lol", "Sounds good")) {
            assertEquals(1, GroupTurns.plan(line, null, 4, false).size)
            val prompt = GroupMembers.prompt("Star", GroupMembers.all, listOf(RoomLine("User", line)), "")
            assertTrue(prompt.contains("Let it end"))
        }
        assertEquals(4, GroupTurns.plan("Sounds good, what next?", null, 4, false).size)
    }

    @Test fun optionalEchoesAreSkippedWithoutHidingQuestionsOrCorrections() {
        val prior = "The clipboard stays on the shelf."
        assertTrue(GroupSocial.keep(prior, true, "I doubt the clipboard stays on the shelf."))
        assertFalse(GroupSocial.keep("Exactly! The clipboard stays on the shelf.", true, prior))
        assertTrue(GroupSocial.keep("The clipboard stays on the shelf?", true, prior))
        assertTrue(GroupSocial.keep("The clipboard stays on the desk.", true, prior))
        assertTrue(GroupSocial.keep("The clipboard stays on the shelf.", false, prior))
    }

    @Test fun preserveHumanTurnAcrossLongRepliesInChatAndVoice() {
        val lines = listOf(RoomLine("User", "Where is Pip?"), RoomLine("Star", "Outside " + "x".repeat(700)),
            RoomLine("Grok", "By the window."))
        for (voice in listOf(true, false)) {
            val p = GroupMembers.prompt("Nova", GroupMembers.all, lines, "", "Alex", voice = voice)
            assertTrue(p.length <= 600)
            assertTrue(p.contains("Alex: Where is Pip?\nStar: Outside"))
            assertTrue(p.endsWith("Grok: By the window."))
            assertFalse(p.contains("[[PASS]]"))
            assertEquals(p.indexOf("Alex:"), p.lastIndexOf("Alex:"))
        }
    }

    @Test fun journalPreservesPauseThroughEditsAndMatchesVisibleNames() {
        val old = JournalEntry("Human: Music box", paused = true)
        val detail = JournalEntry("Other", JournalKind.EVENT, 99L)
        val result = JournalEntry.revise(listOf(detail, old), 1, "Human: Shelf", JournalKind.JOKE, 101L)
        assertEquals(detail, result.last())
        assertEquals(JournalEntry("Human: Shelf", JournalKind.JOKE, 101L, true), result.first())
        assertTrue(result.first().matches("alex", JournalKind.JOKE, "Alex"))
        assertFalse(result.first().matches("human", null, "Alex"))
        assertFalse(result.first().matches("shelf", JournalKind.OPEN, "Alex"))
        assertTrue(JournalEntry.revise(result, null, "human: shelf", JournalKind.NOTE, 102L).first().paused)
    }

    @Test fun newJournalDraftsKeepSensitivityAndAttributionChecks() {
        fun idea(s: String) = GroupPerspectives.suggest(RoomLine("User", s), GroupMembers.all)
        assertEquals(JournalKind.JOKE, JournalKind.suggest(idea("Our inside joke is the crumb ledger.")!!.text))
        assertEquals(JournalKind.OPEN, JournalKind.suggest(idea("We left off at the tower.")!!.text))
        assertEquals(JournalKind.EVENT, JournalKind.suggest(idea("We celebrated the launch.")!!.text))
        assertNull(idea("We left off at my address."))
        assertNull(idea("Our inside joke is the ledger?"))
    }

    @Test fun timingSkipsLegacyTimesAndBackwardsClocks() {
        assertNull(GroupTiming.gap(0, 900000))
        assertNull(GroupTiming.gap(900000, 1000))
        assertNull(GroupTiming.gap(1, 60000))
        assertEquals("1m", GroupTiming.gap(1, 60001))
        assertEquals("2h 3m", GroupTiming.gap(1, 123 * 60000L + 1))
        assertEquals("1d 2h", GroupTiming.gap(1, 26 * 3600000L + 1))
        assertEquals("", GroupTiming.stamp(0, "HH:mm"))
    }

    @Test fun chatTimingSeparatesIdleAndClosedIntervalsAndRequiresConsent() {
        val now = 1800000000000L
        val last = now - 70 * 60000L
        assertEquals("", GroupTiming.context(false, last, "5m", now))
        val clock = GroupTiming.context(true, last, "5m", now)
        assertTrue(clock.contains("chat gap 1h 10m"))
        assertTrue(clock.contains("chat closed 5m"))
        val lines = listOf(RoomLine("User", "What time is it?"))
        GroupMembers.all.forEach { name ->
            assertTrue(GroupMembers.prompt(name, GroupMembers.all, lines, "", timing = clock).contains(clock))
            assertFalse(GroupMembers.prompt(name, GroupMembers.all, lines, "").contains(clock))
        }
        assertFalse(GroupMembers.prompt("Nova", GroupMembers.original, lines, "", voice = true, timing = clock).contains(clock))
        val long = listOf(RoomLine("User", "x".repeat(370), "q".repeat(84)))
        val prompt = GroupMembers.prompt("Nova", GroupMembers.all, long, "y".repeat(120), timing = clock)
        assertTrue(prompt.length <= 600)
        assertTrue(prompt.contains(long.single().words))
    }

    @Test fun invitationCanTransferButNeverAddATurn() = runBlocking {
        val calls = mutableListOf<String>()
        GroupTurns.runRound(GroupMembers.original, latest = { "What do you think, Grok?" },
            eligible = GroupMembers.all) { _, name -> calls.add(name); false }
        assertEquals(listOf("Star", "Grok"), calls)
        assertFalse(GroupTurns.waitForUser("What do you think, Grok?"))
        calls.clear()
        GroupTurns.runRound(GroupMembers.original, latest = { "What do you think, Grok?" }) { _, name ->
            calls.add(name)
            false
        }
        assertEquals(GroupMembers.original, calls)
    }

    @Test fun optionalParticipationNeedsAnExistingReplyAndNoDirectRequest() {
        val prior = RoomLine("Star", "I like the outline.")
        assertFalse(GroupSocial.optional("Nova", emptyList(), prior, false))
        assertFalse(GroupSocial.optional("Nova", listOf("Nova"), prior, true))
        assertTrue(GroupSocial.optional("Nova", emptyList(), prior, true))
        assertFalse(GroupSocial.optional("Nova", emptyList(), RoomLine("Star", "Over to Nova"), true))
        assertNull(GroupSocial.cue("I think Nova liked it."))
        assertEquals("Star", GroupSocial.cue("How about Starai?"))
        assertFalse(GroupSocial.keep("Nova: [[PASS]].", true, "Okay"))
        assertFalse(GroupSocial.keep("Fine!", true, "Fine."))
        assertTrue(GroupSocial.keep("Fine!", false, "Fine."))
        assertTrue(GroupSocial.keep("I would pass on that.", true, "Okay"))
    }

    @Test fun onlyOptionalFollowUpsCanPass() {
        val lines = listOf(RoomLine("Star", "x".repeat(580)))
        val normal = GroupMembers.prompt("Nova", GroupMembers.all, lines, "")
        val optional = GroupMembers.prompt("Nova", GroupMembers.all, lines, "", optional = true)
        assertFalse(normal.contains("[[PASS]]"))
        assertTrue(optional.contains("[[PASS]]"))
        assertTrue(optional.contains("Respond to Star"))
        assertTrue(optional.length <= 600)
    }

    @Test fun suggestionsKeepSpeakerAttributionAndSkipSensitiveOrAmbiguousMessages() {
        assertEquals("Alex: hi", GroupPerspectives.display("Human: hi", "Alex"))
        assertEquals("You: hi", GroupPerspectives.display("Human: hi", ""))
        fun idea(s: String) = GroupPerspectives.suggest(RoomLine("User", s), GroupMembers.all)
        assertEquals("Star", idea("I prefer watercolor art.")?.scope)
        assertEquals("Nova", idea("We decided to move the deadline.")?.scope)
        assertEquals("Grok", idea("I prefer slower combat.")?.scope)
        assertEquals("Everyone", idea("My favorite season is autumn.")?.scope)
        assertNull(idea("I prefer this password for logins."))
        assertNull(idea("I like working on that?"))
        assertNull(idea("@Star I prefer green."))
        assertNull(idea("We decided to share my address."))
        assertNull(idea("[Photo] I love autumn colors."))
        val view = GroupPerspectives.suggest(RoomLine("Nova", "I prefer a darker palette."), GroupMembers.all)
        assertEquals("Nova", view?.scope)
        assertTrue(view!!.text.startsWith("Nova’s view"))
    }

    @Test fun interestsBreakTiesButNeverResurrectUnrelatedMemories() {
        val facts = listOf("Caldera design", "Caldera deadline", "Caldera combat", "Unrelated art colors")
        val lines = listOf(RoomLine("User", "Caldera"))
        for ((i, name) in GroupMembers.all.withIndex()) {
            val recalled = GroupRecall.select(name, lines) { if (it == "Everyone") facts else emptyList() }
            assertEquals(facts[i], recalled.first())
            assertFalse(recalled.contains(facts.last()))
        }
    }

    @Test fun initiativeExplainsOvernightPauseAndRecovery() {
        val on = Initiative(enabled = true)
        assertEquals("Quiet hours until 08:00", on.pauseReason(2, 0, false, true))
        assertNull(on.pauseReason(8, 0, false, true))
        assertNull(on.copy(from = 8).pauseReason(2, 0, false, true))
        assertEquals("Daily limit reached (3/3)", on.pauseReason(12, 3, false, true))
        assertEquals("Waiting for your next message", on.pauseReason(12, 0, true, true))
        assertEquals("Waiting for a new group topic", on.pauseReason(12, 0, false, false))
        assertEquals("Next attempt in 2:00", on.countdown(120))
        assertEquals("Next attempt in 0:09", on.countdown(9))
    }

    @Test fun initiativeQuietHoursAndAttemptCap() {
        assertFalse(Initiative().allowed(12, 0, false, false))
        val on = Initiative(enabled = true, exchanges = true)
        assertTrue(on.quiet(22))
        assertTrue(on.quiet(7))
        assertFalse(on.quiet(8))
        assertFalse(on.copy(from = 9, until = 9).quiet(9))
        assertTrue(on.copy(from = 9, until = 13).quiet(12))
        assertFalse(on.allowed(23, 0, false, false))
        assertFalse(on.allowed(12, 3, true, true))
        assertFalse(on.allowed(12, 1, true, false))
        assertTrue(on.allowed(12, 1, true, true))
        assertFalse(on.copy(exchanges = false).allowed(12, 1, true, true))
    }

    @Test fun initiativeRespectsDirectMessagesAndQuestions() {
        val on = Initiative(enabled = true, exchanges = true)
        val team = GroupMembers.all
        assertEquals("Nova", on.opener(team, emptyList(), "Star"))
        assertNull(on.opener(team, listOf(RoomLine("User", "Hello")), "Star"))
        assertNull(on.opener(team, listOf(RoomLine("Nova", "Your turn?")), "Star"))
        assertNull(on.opener(team, listOf(RoomLine("User", "@Star hello"), RoomLine("Star", "Hey")), ""))
        assertNull(on.opener(team, listOf(RoomLine("User", "Goodnight"), RoomLine("Nova", "Night")), ""))
        assertEquals("Grok", on.answer("Grok, your thoughts?", "Nova", team, 2))
        assertNull(on.answer("Grok, your thoughts?", "Nova", team, 1))
        assertNull(on.answer("Grok, hello", "Nova", GroupMembers.original, 2))
        assertNull(on.answer("Just thinking.", "Nova", team, 2))
    }

    @Test fun initiativeStartsWithoutFabricatingAHumanLine() {
        val prompt = GroupMembers.prompt("Nova", GroupMembers.all, emptyList(), "Enjoys art", initiate = true)
        assertTrue(prompt.contains("Start a fresh"))
        assertTrue(prompt.contains("Enjoys art"))
        assertFalse(prompt.contains("User:"))
        assertTrue(GroupMembers.prompt("Nova", GroupMembers.all, listOf(RoomLine("Star", "a".repeat(500))),
            "b".repeat(120), memories = listOf("c".repeat(140)), initiate = true).length <= 600)
    }

    @Test fun recallOnlyReadsSharedAndCurrentMemberCollections() {
        val reads = mutableSetOf<String>()
        val lines = listOf(RoomLine("User", "Where is the music box?"), RoomLine("Star", "Try the shelf."))
        val matches = GroupRecall.select("Nova", lines) { scope ->
            reads.add(scope)
            when (scope) {
                "Nova" -> listOf("Nova painted the shelf.", "Unrelated project")
                "Everyone" -> listOf("The music box sits on the shelf.")
                else -> error("Wrong collection")
            }
        }
        assertEquals(setOf("Nova", "Everyone"), reads)
        assertEquals(listOf("The music box sits on the shelf.", "Nova painted the shelf."), matches)
        assertTrue(GroupRecall.select("Star", listOf(RoomLine("User", "Hello"))) { matches }.isEmpty())
    }

    @Test fun recallHonorsLimitsAndNeverSplitsSavedFacts() {
        val lines = listOf(RoomLine("User", "x".repeat(370)))
        val fact = "a".repeat(140)
        val result = GroupMembers.prompt("Nova", GroupMembers.all, lines, "", memories = listOf(fact))
        assertTrue(result.length <= 600)
        assertTrue(result.contains(lines.single().words))
        assertFalse(result.contains("aaa"))
        val prompt = GroupMembers.prompt("Nova", GroupMembers.all, listOf(RoomLine("User","Music?")),
            "profile", memories = listOf("The music box is red."))
        assertTrue(prompt.contains("The music box is red."))
        assertTrue(prompt.contains("profile"))
    }

    @Test fun memoryEditsDeduplicateAndRejectOverflow() {
        val initial = listOf("Old", "Other")
        assertEquals(listOf("New", "Other"), GroupRecall.revise(initial, 0, " New "))
        assertEquals(listOf("other", "Old"), GroupRecall.revise(initial, null, "other"))
        val full = List(GroupRecall.limit) { "item $it" }
        assertTrue(runCatching { GroupRecall.revise(full, null, "extra") }.isFailure)
        assertEquals(GroupRecall.limit, GroupRecall.revise(full, 0, "replacement").size)
    }

    @Test fun groupNameReplacesInternalLabelsAndKeepsNotesSeparate() {
        val lines = listOf(RoomLine("User", "Earlier"), RoomLine("Nova", "Hi"),
            RoomLine("User", "Now", "User: Earlier"))
        for (name in GroupMembers.all) {
            val prompt = GroupMembers.prompt(name, GroupMembers.all, lines, "member note", "Alex")
            assertTrue(prompt.contains("Alex: Now"))
            assertTrue(prompt.contains("Reply to: Alex: Earlier"))
            assertTrue(prompt.contains("member note"))
            assertFalse(prompt.contains("User:"))
            assertFalse(prompt.contains("one sentence"))
        }
        assertEquals("User", lines.first().speaker)
    }

    @Test fun shortAcknowledgementsAndQuestionsYield() {
        assertEquals(1, GroupTurns.plan("lol!", null, 4, false).size)
        assertEquals(4, GroupTurns.plan("Thanks, can you explain?", null, 4, false).size)
        assertTrue(GroupTurns.waitForUser("Alex, where did you put it?", "Alex"))
        assertFalse(GroupTurns.waitForUser("Nova, what did Alex say?", "Alex"))
    }

    @Test fun followNamedSpeakerWithoutAutomaticEncores() = runBlocking {
        val seen = mutableListOf<String>()
        var reply = ""
        GroupTurns.runRound(GroupMembers.all + "Star", latest = { reply }) { _, name ->
            seen.add(name)
            reply = if (name == "Star") "Grok, what happened?" else "No idea."
            false
        }
        assertEquals(listOf("Star", "Grok", "Nova"), seen)
    }

    @Test fun repeatedSpeakerNeedsAnInvitation() = runBlocking {
        val seen = mutableListOf<String>()
        var reply = ""
        GroupTurns.runRound(GroupMembers.original + GroupMembers.original, latest = { reply }) { _, name ->
            seen.add(name)
            reply = if (name == "Nova") "Star, you saw it?" else "Yeah."
            false
        }
        assertEquals(listOf("Star", "Nova", "Star"), seen)
    }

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
