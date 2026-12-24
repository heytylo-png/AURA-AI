package com.example.voice

/** Transport-neutral contracts for the opt-in live audio prototype.
 * No network connection or microphone is opened by these contracts.
 */
internal enum class CallParticipant { USER, STAR, NOVA }

internal data class CallAudioFrame(
    val source: CallParticipant,
    val pcm16: ByteArray,
    val sampleRateHz: Int,
    val generation: Long
) {
    init {
        require(sampleRateHz > 0)
        require(pcm16.size % 2 == 0)
    }
}

/** Each endpoint receives other participants' actual audio, never its own. */
internal interface LiveCallEndpoint {
    val participant: CallParticipant
    suspend fun receive(frame: CallAudioFrame)
    suspend fun interrupt(generation: Long)
}

/** A single session owner must serialize calls to this router.
 * Generation IDs reject stale output after a barge-in.
 */
internal class LiveCallAudioRouter(private val endpoints: List<LiveCallEndpoint>) {
    var generation: Long = 0
        private set

    init {
        require(endpoints.map { it.participant }.distinct().size == endpoints.size)
    }

    suspend fun route(frame: CallAudioFrame) {
        if (frame.generation != generation) return
        for (endpoint in endpoints) {
            if (endpoint.participant != frame.source) {
                endpoint.receive(frame.copy(pcm16 = frame.pcm16.copyOf()))
            }
        }
    }

    suspend fun interrupt() {
        generation++
        for (endpoint in endpoints) endpoint.interrupt(generation)
    }
}
