package com.example.voice

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal interface LiveAudioGateway {
    suspend fun nova(frame: CallAudioFrame): LiveAudioReply
    suspend fun listen(frame: CallAudioFrame): LiveAudioObservation
    suspend fun speakStar(text: String, generation: Long): LiveAudioReply
}

/** One explicit run, three audible replies. No retry, continuous loop or text-only fallback.
 * Star receives an audio model's description, not native audio inside Claude.
 */
internal suspend fun runLiveAudioRound(
    initial: CallAudioFrame,
    gateway: LiveAudioGateway,
    reasonStar: suspend (LiveAudioObservation) -> String,
    onPhase: (String) -> Unit,
    checkEnabled: () -> Unit,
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
    phase("Nova processing user audio")
    val first = gateway.nova(initial)
    play(first, CallParticipant.NOVA)
    phase("Audio listener analyzing Nova's waveform for Star")
    val heard = gateway.listen(first.frame)
    phase("Star processing the listener's report")
    val text = reasonStar(heard).trim().take(200).trimEnd { it.isHighSurrogate() }
    check(text.isNotBlank()) { "Star returned no reply." }
    phase("Rendering Star's voice")
    val star = gateway.speakStar(text, initial.generation)
    play(star, CallParticipant.STAR)
    phase("Nova processing Star's actual audio")
    play(gateway.nova(star.frame), CallParticipant.NOVA)
    phase("Audio round complete")
}
