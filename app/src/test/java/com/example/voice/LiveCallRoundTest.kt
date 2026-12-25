package com.example.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LiveCallRoundTest {
    private val user = CallAudioFrame(CallParticipant.USER, byteArrayOf(1, 0), LIVE_PCM_HZ, 7)
    private val nova = CallAudioFrame(CallParticipant.NOVA, byteArrayOf(2, 0), LIVE_PCM_HZ, 7)
    private val star = CallAudioFrame(CallParticipant.STAR, byteArrayOf(3, 0), LIVE_PCM_HZ, 7)

    @Test fun waveWrapPreservesPcmBytesAndFormat() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val wave = pcmWave(bytes)
        val header = ByteBuffer.wrap(wave).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(48, wave.size)
        assertEquals(40, header.getInt(4))
        assertEquals(24000, header.getInt(24))
        assertEquals(4, header.getInt(40))
        assertArrayEquals(bytes, wave.copyOfRange(44, wave.size))
    }

    @Test fun actualWaveformsArePassedInOrderWithoutTextSubstitution() = runBlocking {
        val inputs = mutableListOf<CallAudioFrame>()
        val output = mutableListOf<CallParticipant>()
        val report = LiveAudioObservation("heard words", "audible report")
        val gateway = object : LiveAudioGateway {
            override suspend fun nova(frame: CallAudioFrame): LiveAudioReply {
                inputs.add(frame)
                return LiveAudioReply(nova, "caption only")
            }
            override suspend fun listen(frame: CallAudioFrame): LiveAudioObservation {
                assertArrayEquals(nova.pcm16, frame.pcm16)
                return report
            }
            override suspend fun speakStar(text: String, generation: Long): LiveAudioReply {
                assertEquals("Star answer", text)
                assertEquals(7L, generation)
                return LiveAudioReply(star, text)
            }
        }
        runLiveAudioRound(user, gateway, reasonStar = {
            assertEquals(report, it)
            "Star answer"
        }, onPhase = {}, checkEnabled = {}, onReply = { output.add(it.frame.source) })
        assertEquals(listOf(CallParticipant.USER, CallParticipant.STAR), inputs.map { it.source })
        assertArrayEquals(user.pcm16, inputs[0].pcm16)
        assertArrayEquals(star.pcm16, inputs[1].pcm16)
        assertEquals(listOf(CallParticipant.NOVA, CallParticipant.STAR, CallParticipant.NOVA), output)
    }

    @Test fun cancellationDuringFirstPlaybackPreventsFurtherProviderCalls() = runBlocking {
        var calls = 0
        val gateway = object : LiveAudioGateway {
            override suspend fun nova(frame: CallAudioFrame): LiveAudioReply {
                calls++
                return LiveAudioReply(nova, "caption")
            }
            override suspend fun listen(frame: CallAudioFrame): LiveAudioObservation = error("Must not listen")
            override suspend fun speakStar(text: String, generation: Long): LiveAudioReply = error("Must not speak")
        }
        try {
            runLiveAudioRound(user, gateway, reasonStar = { error("Must not reason") },
                onPhase = {}, checkEnabled = {}, onReply = { throw CancellationException("Stop") })
            fail("Expected cancellation")
        } catch (_: CancellationException) {}
        assertEquals(1, calls)
    }

    @Test fun routerNeverEchoesAndRejectsStaleGeneration() = runBlocking {
        val received = mutableListOf<CallParticipant>()
        val interrupted = mutableListOf<Long>()
        val endpoints = CallParticipant.entries.map { who ->
            object : LiveCallEndpoint {
                override val participant = who
                override suspend fun receive(frame: CallAudioFrame) { received.add(who) }
                override suspend fun interrupt(generation: Long) { interrupted.add(generation) }
            }
        }
        val router = LiveCallAudioRouter(endpoints)
        val frame = user.copy(generation = 0)
        router.route(frame)
        assertEquals(listOf(CallParticipant.STAR, CallParticipant.NOVA), received)
        router.interrupt()
        router.route(frame)
        assertEquals(2, received.size)
        assertEquals(listOf(1L, 1L, 1L), interrupted)
    }

    @Test fun extendedRoundsRespectBudgetAndOverlapListeningWithPlayback() = runBlocking {
        for (limit in listOf(1, 3, 6, 12)) {
            var plays = 0
            var listens = 0
            var requests = 0
            val gateway = object : LiveAudioGateway {
                override suspend fun nova(frame: CallAudioFrame): LiveAudioReply {
                    assertEquals(if (plays == 0) CallParticipant.USER else CallParticipant.STAR, frame.source)
                    return LiveAudioReply(nova, "Nova")
                }
                override suspend fun listen(frame: CallAudioFrame): LiveAudioObservation {
                    listens++
                    return LiveAudioObservation("text", "sound")
                }
                override suspend fun speakStar(text: String, generation: Long) = LiveAudioReply(star, text)
            }
            runLiveAudioRound(user, gateway, { "Star" }, {}, {}, replyLimit = limit,
                beforeAudioRequest = { requests++ }, onReply = {
                    kotlinx.coroutines.yield()
                    plays++
                    if (plays % 2 == 1 && plays < limit) assertEquals((plays + 1) / 2, listens)
                })
            assertEquals(limit, plays)
            assertEquals(limit / 2, listens)
            assertEquals(limit, requests)
        }
    }
}
