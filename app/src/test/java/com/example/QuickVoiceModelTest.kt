package com.example

import com.example.ai.AiProviderRequest
import com.example.ai.ClaudeRelayProvider
import com.example.auth.RelayTokenSource
import com.example.data.model.AiIdentityConfig
import com.example.voice.TalkPacing
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Spoken conversation asks the relay for its quicker model; typed chat never does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class QuickVoiceModelTest {
    private val tokens = object : RelayTokenSource {
        override fun accessId(): String = "uid"
        override suspend fun idToken(forceRefresh: Boolean): String = "token"
    }

    private fun reply() = MockResponse()
        .setHeader("content-type", "text/event-stream")
        .setBody(
            "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"hi\"}}\n\n" +
                "event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n"
        )

    @Test fun quickIsSentOnlyWhenAsked() = runBlocking<Unit> {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(reply())
            server.enqueue(reply())
            val provider = ClaudeRelayProvider(server.url("/").toString(), tokens)
            provider.generateStream(AiProviderRequest(prompt = "hey", identity = AiIdentityConfig())).toList()
            provider.generateStream(AiProviderRequest(prompt = "hey", identity = AiIdentityConfig(), quick = true)).toList()
            val typed = JSONObject(server.takeRequest().body.readUtf8())
            val spoken = JSONObject(server.takeRequest().body.readUtf8())
            assertFalse(typed.has("quick"))
            assertEquals(true, spoken.getBoolean("quick"))
        } finally {
            server.shutdown()
        }
    }

    @Test fun regularTalkStyleReachesRelayEvenWithQuickVoiceOff() = runBlocking<Unit> {
        val server = MockWebServer()
        server.start()
        try {
            val provider = ClaudeRelayProvider(server.url("/").toString(), tokens)
            val typed = AiProviderRequest(prompt = "hey", identity = AiIdentityConfig())
            val spoken = typed.copy(homeTalk = true)
            for (request in listOf(spoken, typed.copy(quick = true))) {
                server.enqueue(reply())
                provider.generateStream(request).toList()
                val body = JSONObject(server.takeRequest().body.readUtf8())
                assertEquals(request.homeTalk, body.getString("system").contains(TalkPacing.HOME))
                assertEquals(request.quick, body.has("quick"))
                assertFalse(body.has("homeTalk"))
            }
        } finally {
            server.shutdown()
        }
    }
}
