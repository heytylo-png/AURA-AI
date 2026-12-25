package com.example.voice

import java.util.TimeZone
import org.junit.Assert.*
import org.junit.Test

class LiveLimitTest {
    private val nova = "/v1/live-audio/nova"
    private val star = "/v1/live-audio/star-speech"

    @Test fun dailyResetUsesNextUtcBoundary() {
        val zone = TimeZone.getTimeZone("GMT-06:00")
        assertTrue(liveLimitMessage(nova, "daily_limit", 86_399_999L, zone).contains("Jan 1, 6:00 PM"))
        assertTrue(liveLimitMessage(star, "daily_spend", 86_400_000L, zone).contains("Jan 2, 6:00 PM"))
    }

    @Test fun distinguishesRequestsFromSpendingAndIdentifiesSharedPools() {
        assertTrue(liveLimitMessage(star, "daily_limit").contains("Star voice daily"))
        assertTrue(liveLimitMessage(nova, "daily_limit").contains("Nova audio daily"))
        assertTrue(liveLimitMessage(nova, "daily_spend").contains("spending cap"))
        assertTrue(liveLimitMessage("/v1/listen", "rate_limited").contains("shared media"))
        assertTrue(liveLimitMessage(star, "rate_limited").contains("shared speech"))
        assertTrue(liveLimitMessage(nova, null).contains("No reset time"))
    }
}
