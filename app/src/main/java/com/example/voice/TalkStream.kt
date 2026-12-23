package com.example.voice

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive

/**
 * One spoken turn. Only the saved reply can release the second part. Synthesis
 * may overlap playback, but the player accepts a single utterance at a time.
 */
internal class TalkStream(val opening: String) {
    private val tail = CompletableDeferred<String>()

    fun finish(plainText: String) {
        tail.complete(SpokenOpening.remainder(opening, plainText))
    }

    suspend fun play(
        prepare: suspend (String) -> File?,
        start: (String, File?) -> Boolean,
        waitUntilIdle: suspend () -> Unit,
        waiting: () -> Unit
    ): Boolean = coroutineScope {
        var queued: File? = null
        // start takes ownership of an audio file, including cleanup on a failed start.
        fun handOff(text: String): Boolean {
            ensureActive()
            val started = start(text, queued)
            queued = null
            return started
        }
        try {
            queued = prepare(opening)
            if (!handOff(opening)) return@coroutineScope false
            val next = async {
                val text = tail.await()
                if (text.isNotEmpty()) queued = prepare(text)
                text
            }
            waitUntilIdle()
            ensureActive()
            // Keep the hands-free listener closed in the gap between parts.
            if (!next.isCompleted) waiting()
            val text = next.await()
            text.isNotEmpty() && handOff(text)
        } finally {
            queued?.delete()
        }
    }
}
