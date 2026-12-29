package com.example

import com.example.apartment.grokError
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class GrokErrorTest {
    @Test fun distinguishesProviderFromPhoneAndRelay() {
        assertTrue(grokError(502, "xai_billing").contains("credits"))
        assertTrue(grokError(502, "xai_key_rejected").contains("API key"))
        assertTrue(grokError(502, "xai_rate").contains("xAI"))
        assertTrue(grokError(429, "daily_limit").contains("Aura"))
        assertTrue(grokError(403, null).contains("phone"))
        assertTrue(grokError(503, "grok_not_configured").contains("deployment"))
    }

    @Test fun neverDisplaysUntrustedText() {
        val message = grokError(502, "secret provider detail")
        assertFalse(message.contains("secret"))
        assertTrue(message.contains("502"))
    }
}
