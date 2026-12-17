package com.example

import com.example.ai.AiProviderRequest
import com.example.ai.ClaudeRelayProvider
import com.example.ai.forCloud
import com.example.auth.RelayTokenSource
import com.example.data.model.AiIdentityConfig
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** TEMPORARY diagnostic (self-file check): writes the exact request a new typed chat sends, secrets redacted. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SelfFileRequestLogTest {
    private val tokens = object : RelayTokenSource {
        override fun accessId(): String = "uid"
        override suspend fun idToken(forceRefresh: Boolean): String = "token"
    }

    @Test fun logNewChatRequest() = runBlocking<Unit> {
        val server = MockWebServer()
        server.start()
        val out = StringBuilder()
        try {
            for ((label, share) in listOf("sharing OFF" to false, "sharing ON" to true)) {
                server.enqueue(MockResponse().setHeader("content-type", "text/event-stream").setBody(
                    "event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n"))
                // As the app sends it: identity as saved on a fresh install (default self file), through the cloud gate.
                val identity = AiIdentityConfig(
                    name = "Starai",
                    coreValues = "Clarity, Autonomy, Proactivity, High Reliability, Learning",
                    customDirectives = "Proactively identify reusable insights, propose tasks when commitments are made, and respect human supervision."
                )
                val req = AiProviderRequest(prompt = "hey", identity = identity).forCloud(share)
                ClaudeRelayProvider(server.url("/").toString(), tokens).generateStream(req).toList()
                val r = server.takeRequest()
                out.appendLine("===== NEW CHAT, $label =====")
                out.appendLine("${r.method} ${r.path}")
                r.headers.forEach { (k, v) ->
                    out.appendLine("$k: " + if (k.equals("authorization", true) || k.contains("token", true)) "[REDACTED]" else v)
                }
                val body = JSONObject(r.body.readUtf8())
                out.appendLine("--- system ---")
                out.appendLine(body.opt("system").toString())
                body.remove("system")
                out.appendLine("--- rest of body ---")
                out.appendLine(body.toString(2))
            }
        } finally {
            server.shutdown()
        }
        File("build/selfcheck").mkdirs()
        File("build/selfcheck/request.txt").writeText(out.toString())
    }
}
