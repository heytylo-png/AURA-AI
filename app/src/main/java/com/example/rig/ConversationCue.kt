package com.example.rig

import com.example.voice.VoiceState

/** The avatar receives a coarse column, never a copy of the draft. */
internal fun readingColumn(length: Int, active: Boolean): Int =
    if (active && length > 0) ((length - 1) / 5) % 6 else -1

/** One owner for animation on both sides of the Star / Type transition. */
internal fun conversationCue(
    voice: VoiceState,
    speakingFace: StarAttention?,
    generatingHere: Boolean,
    hasTokens: Boolean,
    readingPosition: Int,
    reaction: StarAttention?,
): StarAttention = when {
    voice == VoiceState.LISTENING -> StarAttention.LISTENING
    voice == VoiceState.SPEAKING || speakingFace != null ->
        speakingFace?.takeUnless { it == StarAttention.IDLE } ?: StarAttention.SPEAKING
    voice == VoiceState.PROCESSING -> StarAttention.THINKING
    // A fresh edit interrupts the performance, never the reply being saved.
    readingPosition >= 0 -> StarAttention.TYPING
    generatingHere -> if (hasTokens) StarAttention.REPLYING else StarAttention.THINKING
    else -> reaction ?: StarAttention.IDLE
}
