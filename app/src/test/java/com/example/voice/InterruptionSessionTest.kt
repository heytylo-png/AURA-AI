package com.example.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InterruptionSessionTest {
    private class Mic : InterruptionSession.Input {
        lateinit var ready: () -> Unit
        lateinit var partial: (String) -> Unit
        lateinit var result: (String?, Boolean) -> Unit
        var closes = 0

        override fun listen(ready: () -> Unit, partial: (String) -> Unit, result: (String?, Boolean) -> Unit) {
            this.ready = ready
            this.partial = partial
            this.result = result
        }

        override fun close() {
            closes++
            result(null, false) // Some recognizers deliver a final error while being cancelled.
        }
    }

    private class Trial {
        var eligible = true
        var accept = true
        var closeAtClaim = false
        var claims = 0
        var failures = 0
        var ready = false
        val inputs = mutableListOf<Mic>()
        val timers = mutableMapOf<Long, () -> Unit>()
        val finishes = mutableListOf<String?>()
        val session = InterruptionSession(
            spoken = "The lantern is glowing.", previous = "We arrived at dusk.",
            input = { Mic().also { inputs.add(it) } },
            later = { delay, run ->
                check(timers.put(delay, run) == null)
                val cancel: () -> Unit = { timers.remove(delay) }
                cancel
            },
            eligible = { eligible },
            takeTurn = ::claim,
            finish = { finishes.add(it) },
            unavailable = { failures++ },
            listening = { ready = it }
        )
        init { session.start() }

        private fun claim(): Boolean {
            claims++
            session.playbackEnded() // Stopping playback can synchronously notify the monitor.
            if (closeAtClaim) session.cancel()
            return accept
        }

        fun confirm() {
            inputs.single().partial("Why did this happen")
            assertFalse(session.captured)
            inputs.single().partial("Why did this happen yesterday")
            assertTrue(session.captured)
        }

        fun fire(delay: Long) = checkNotNull(timers.remove(delay)).invoke()

        fun assertDone(text: String? = null, errors: Int = 0) {
            assertEquals(listOf(text), finishes)
            assertEquals(errors, failures)
            assertTrue(timers.isEmpty())
            assertFalse(ready)
            inputs.forEach { assertEquals(1, it.closes) }
        }
    }

    @Test fun confirmedPartialKeepsTheSameMicAndOnlySendsTheCorrectedFinalOnce() {
        val t = Trial()
        t.confirm()
        val mic = t.inputs.single()
        assertEquals(0, mic.closes)
        assertTrue(t.finishes.isEmpty())
        assertEquals(setOf(15_000L), t.timers.keys)
        mic.result("Why did this happen last night?", false)
        mic.result("This is a duplicate.", true)
        t.session.cancel()
        t.assertDone("Why did this happen last night?")
        assertEquals(1, t.claims)
    }

    @Test fun stopCommandsInterruptWithoutSendingAChatMessage() {
        for (command in listOf("Stop!", "Star, please stop.", "Hold on.", "Stop, please.", "Please Star, stop.")) {
            val t = Trial()
            t.inputs.single().result(command, true)
            assertEquals(1, t.claims)
            t.assertDone()
        }
    }

    @Test fun closingDuringClaimCannotArmANewTimer() {
        val t = Trial()
        t.closeAtClaim = true
        t.inputs.single().result("Wait, I meant tomorrow.", true)
        t.assertDone()
    }

    @Test fun oldCallbacksCannotClaimAfterCancellationPlaybackEndOrRevocation() {
        for (end in listOf<(Trial) -> Unit>({ it.session.cancel() }, { it.session.playbackEnded() },
            { it.eligible = false }, { it.fire(45_000) })) {
            val t = Trial()
            end(t)
            t.inputs.single().result("Why did this happen?", false)
            assertEquals(0, t.claims)
            t.assertDone()
        }
    }

    @Test fun losingOwnershipAtClaimOrBeforeFinalDiscardsTheMessage() {
        val rejected = Trial()
        rejected.accept = false
        rejected.inputs.single().result("Why did this happen?", false)
        rejected.assertDone()
        val revoked = Trial()
        revoked.confirm()
        revoked.eligible = false
        revoked.inputs.single().result("Why did this happen?", false)
        revoked.assertDone()
    }

    @Test fun timeoutErrorOrRevisedEchoNeverSendsAnEarlierPartial() {
        for (end in listOf<(Trial) -> Unit>({ it.fire(15_000) }, { it.inputs.single().result(null, false) },
            { it.inputs.single().result("The lantern is glowing.", true) })) {
            val t = Trial()
            t.confirm()
            end(t)
            t.inputs.single().result("Ignore this late result.", true)
            t.assertDone()
        }
        val failed = Trial()
        failed.inputs.single().result(null, false)
        failed.assertDone(errors = 1)
    }

    @Test fun ignoredSpeechHasABoundedRetryBudgetAndNoStaleInputCanTakeOver() {
        val t = Trial()
        t.session.start()
        for (text in listOf("We arrived at dusk.", "Yeah", "The lantern is glowing.")) {
            val old = t.inputs.last()
            old.result(text, true)
            assertEquals(1, old.closes)
            t.fire(350)
            old.result("Why did this happen?", false)
        }
        t.inputs.last().result(null, true)
        assertEquals(4, t.inputs.size)
        assertEquals(0, t.claims)
        t.assertDone()
    }

    @Test fun micBadgeRequiresReadinessAndIgnoresLateCallbacks() {
        val t = Trial()
        val first = t.inputs.single()
        assertFalse(t.ready)
        first.ready()
        assertTrue(t.ready)
        first.result("yeah", true)
        assertFalse(t.ready)
        t.fire(350)
        first.ready()
        assertFalse(t.ready)
        t.inputs.last().ready()
        assertTrue(t.ready)
        t.session.playbackEnded()
        t.inputs.last().ready()
        t.assertDone()
    }

    @Test fun cancellingDuringRetryDoesNotReopenTheMic() {
        val t = Trial()
        t.inputs.single().result(null, true)
        val stale = t.timers.getValue(350L)
        t.session.cancel()
        stale()
        assertEquals(1, t.inputs.size)
        t.assertDone()
    }
}
