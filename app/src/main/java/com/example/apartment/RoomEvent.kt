package com.example.apartment

/** A past observation only. No free text, chat history, room assets or disk storage. */
internal enum class RoomEvent(val wire: String, val description: String) {
    START("scene.music.start", "Music box scene started"),
    STOP("scene.music.stop", "Music box scene stopped")
}

internal class RecentScene {
    private var event: RoomEvent? = null
    private var observedAt = 0L

    fun record(raw: String?, now: Long) {
        val known = RoomEvent.entries.firstOrNull { it.wire == raw } ?: return
        event = known
        observedAt = now
    }

    fun take(now: Long): RoomEvent? {
        val last = event
        event = null
        return last?.takeIf { now - observedAt in 0L until 300_000L }
    }

    companion object {
        // Confined to the main thread. Opening Group Talk consumes the observation.
        val pending = RecentScene()
    }
}
