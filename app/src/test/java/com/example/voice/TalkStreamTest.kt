package com.example.voice

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TalkStreamTest {
    @Test fun savedRemainderPreparesDuringTheOpeningButWaitsToPlay() = runBlocking<Unit> {
        withTimeout(5000) {
            val stream = TalkStream("One peanut.")
            val heard = mutableListOf<String>()
            val ready = CompletableDeferred<Unit>()
            val idle = CompletableDeferred<Unit>()
            val playing = async {
                stream.play(
                    prepare = { if (it == "Every day.") ready.complete(Unit); null },
                    start = { text, _ -> heard.add(text) },
                    waitUntilIdle = { idle.await() },
                    waiting = {}
                )
            }
            stream.finish("One peanut. Every day.")
            stream.finish("One peanut. Repeat it.")
            ready.await()
            assertEquals(listOf("One peanut."), heard)
            idle.complete(Unit)
            assertTrue(playing.await())
            assertEquals(listOf("One peanut.", "Every day."), heard)
        }
    }

    @Test fun aLateCommitHoldsTheMicAndCannotRepeatTheOpening() = runBlocking<Unit> {
        withTimeout(5000) {
            val stream = TalkStream("Careful.")
            val heard = mutableListOf<String>()
            val gap = CompletableDeferred<Unit>()
            val playing = async {
                stream.play({ null }, { text, _ -> heard.add(text) }, {}, { gap.complete(Unit) })
            }
            gap.await()
            assertFalse(playing.isCompleted)
            assertEquals(listOf("Careful."), heard)
            stream.finish("Careful.")
            assertFalse(playing.await())
            assertEquals(listOf("Careful."), heard)
        }
    }

    @Test fun cuttingInDropsThePrefetchedFileAndSuppressesPlayback() = runBlocking<Unit> {
        withTimeout(5000) {
            val stream = TalkStream("Wait.")
            val heard = mutableListOf<String>()
            val ready = CompletableDeferred<Unit>()
            val idle = CompletableDeferred<Unit>()
            val file = File.createTempFile("test-tail", ".mp3")
            try {
                val playing = async {
                    stream.play(
                        prepare = { if (it == "Wait.") null else file.also { ready.complete(Unit) } },
                        start = { text, _ -> heard.add(text) },
                        waitUntilIdle = { idle.await() },
                        waiting = {}
                    )
                }
                stream.finish("Wait. One more thing.")
                ready.await()
                playing.cancelAndJoin()
                idle.complete(Unit)
                assertFalse(file.exists())
                assertEquals(listOf("Wait."), heard)
            } finally {
                file.delete()
            }
        }
    }
}
