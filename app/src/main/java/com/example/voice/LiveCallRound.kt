package com.example.voice

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal interface LiveAudioGateway {
    suspend fun nova(frame: CallAudioFrame): LiveAudioReply
    suspend fun listen(frame: CallAudioFrame): LiveAudioObservation
    suspend fun speakStar(text: String, generation: Long): LiveAudioReply
}

/** One foreground run. Requests are never retried.
 * Star receives an audio model's description, not native audio inside Claude.
 */
internal suspend fun runLiveAudioRound(
    initial: CallAudioFrame,
    gateway: LiveAudioGateway,
    reasonStar: suspend (LiveAudioObservation) -> String,
    onPhase: (String) -> Unit,
    checkEnabled: () -> Unit,
    replyLimit: Int = 3,
    beforeAudioRequest: suspend () -> Unit = {},
    onReply: suspend (LiveAudioReply) -> Unit
) {
    require(initial.source == CallParticipant.USER)
    suspend fun phase(text: String) {
        currentCoroutineContext().ensureActive()
        checkEnabled()
        onPhase(text)
    }
    suspend fun play(reply: LiveAudioReply, expected: CallParticipant) {
        require(reply.frame.source == expected && reply.frame.generation == initial.generation &&
            reply.frame.sampleRateHz == LIVE_PCM_HZ)
        phase(if (expected == CallParticipant.NOVA) "Nova audio playing" else "Star audio playing")
        onReply(reply)
    }
    require(replyLimit in 1..12)
    var source = initial
    var remaining = replyLimit
    while (remaining > 0) {
        beforeAudioRequest()
        phase(if (source.source == CallParticipant.USER) "Nova listening to you" else "Nova listening to Star")
        val nova = gateway.nova(source)
        remaining--
        if (remaining == 0) {
            play(nova, CallParticipant.NOVA)
            break
        }
        // The listener can work on the waveform while it plays. Cancel both on interruption.
        val heard = coroutineScope {
            val report = async {
                beforeAudioRequest()
                currentCoroutineContext().ensureActive()
                checkEnabled()
                gateway.listen(nova.frame)
            }
            play(nova, CallParticipant.NOVA)
            if (!report.isCompleted) phase("Star listening")
            report.await()
        }
        phase("Star thinking")
        val text = reasonStar(heard).trim().take(200).trimEnd { it.isHighSurrogate() }
        check(text.isNotBlank()) { "Star returned no reply." }
        phase("Preparing Star’s voice")
        val star = gateway.speakStar(text, initial.generation)
        play(star, CallParticipant.STAR)
        source = star.frame
        remaining--
    }
    phase("Audio round complete")
}
