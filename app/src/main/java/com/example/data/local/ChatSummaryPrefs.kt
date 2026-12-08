package com.example.data.local

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What the app remembers about "Summarize this chat": one flag per chat (set once a summary was drafted or the
 * offer was dismissed, so that chat is never offered again) and the switch for the automatic offer.
 * Kept in the phone's settings, not the database, so no migration is needed.
 */
class ChatSummaryPrefs(private val prefs: SharedPreferences) {
    private val _handled = MutableStateFlow(load())
    /** Ids of chats that were summarized or whose offer was dismissed. */
    val handled: StateFlow<Set<Long>> = _handled.asStateFlow()

    private val _autoOffer = MutableStateFlow(prefs.getBoolean(KEY_AUTO, true))
    /** The user's "Offer to summarize quiet chats" switch (on by default). */
    val autoOffer: StateFlow<Boolean> = _autoOffer.asStateFlow()

    private fun load(): Set<Long> = prefs.getStringSet(KEY_HANDLED, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    fun isHandled(sessionId: Long) = sessionId in _handled.value

    /** This chat is never offered a summary again (a summary can still be asked for from the chat menu). */
    fun markHandled(sessionId: Long) {
        if (isHandled(sessionId)) return
        val next = _handled.value + sessionId
        prefs.edit().putStringSet(KEY_HANDLED, next.map { it.toString() }.toSet()).apply()
        _handled.value = next
    }

    /** A deleted chat's flag is dropped. */
    fun forget(sessionId: Long) {
        if (!isHandled(sessionId)) return
        val next = _handled.value - sessionId
        prefs.edit().putStringSet(KEY_HANDLED, next.map { it.toString() }.toSet()).apply()
        _handled.value = next
    }

    fun setAutoOffer(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO, enabled).apply()
        _autoOffer.value = enabled
    }

    private companion object {
        const val KEY_HANDLED = "chat_summary_handled"
        const val KEY_AUTO = "chat_summary_auto_offer"
    }
}
