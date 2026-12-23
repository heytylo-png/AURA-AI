package com.example.voice

/** One playback segment. All calls, including callbacks and timers, run on the main thread. */
internal class InterruptionSession(
    private val spoken: String,
    private val previous: String,
    private val input: () -> Input?,
    private val later: (Long, () -> Unit) -> (() -> Unit),
    private val eligible: () -> Boolean,
    private val takeTurn: () -> Boolean,
    private val finish: (String?) -> Unit,
    private val unavailable: () -> Unit,
    private val listening: (Boolean) -> Unit
) {
    interface Input {
        fun listen(ready: () -> Unit, partial: (String) -> Unit, result: (String?, Boolean) -> Unit)
        fun close()
    }

    private var source: Input? = null
    private var timeout: (() -> Unit)? = null
    private var retry: (() -> Unit)? = null
    private var attempts = 0
    private var closed = false
    var captured = false
        private set

    fun start() {
        if (closed || source != null || attempts != 0) return
        // Never leave a recognizer open indefinitely, even if Android stops calling back.
        timeout = later(45_000) { cancel() }
        listen()
    }

    private fun listen() {
        if (closed || !eligible()) return cancel()
        val mic = runCatching { input() }.getOrNull() ?: return fail()
        source = mic
        attempts++
        val filter = InterruptionFilter(spoken, previous)
        try {
            mic.listen(
                ready = {
                    if (source === mic && !captured) {
                        if (eligible()) listening(true) else cancel()
                    }
                },
                partial = partial@{ words ->
                    if (source !== mic || captured) return@partial
                    if (!eligible()) return@partial cancel()
                    if (filter.evaluate(words, false) != null) claim()
                },
                result = result@{ words, retryable ->
                    if (source !== mic) return@result
                    if (!eligible()) return@result cancel()
                    val message = filter.evaluate(words, true)
                    when {
                        message != null -> {
                            if (!captured) claim()
                            if (!closed) end(message.takeUnless { InterruptionFilter.playbackOnly(it) })
                        }
                        captured -> cancel() // A partial is never sent as a message.
                        !retryable -> fail()
                        attempts >= 4 -> cancel()
                        else -> {
                            releaseInput()
                            retry = later(350) { listen() }
                        }
                    }
                }
            )
        } catch (_: Exception) {
            if (source === mic) fail()
        }
    }

    private fun claim() {
        // Stopping audio ends playback synchronously. Keep this very same mic through
        // the final result so the beginning of the user's thought is not lost.
        captured = true
        if (!takeTurn()) return cancel()
        if (closed) return
        timeout?.invoke()
        timeout = later(15_000) { cancel() }
    }

    fun playbackEnded() {
        if (!captured) cancel()
    }

    fun cancel() = end(null)

    private fun fail() {
        cancel()
        unavailable()
    }

    private fun releaseInput() {
        val old = source
        source = null
        listening(false)
        old?.close()
    }

    private fun end(text: String?) {
        if (closed) return
        closed = true
        retry?.invoke()
        timeout?.invoke()
        releaseInput()
        finish(text)
    }
}
