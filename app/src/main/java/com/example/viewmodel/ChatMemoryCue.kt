package com.example.viewmodel

/** Transient UI events. Never carry memory contents, IDs of memories or draft text. */
internal sealed class ChatMemoryCue(val sessionId: Long) {
    class Sent(sessionId: Long, val count: Int) : ChatMemoryCue(sessionId)
    class Saved(sessionId: Long) : ChatMemoryCue(sessionId)
}
