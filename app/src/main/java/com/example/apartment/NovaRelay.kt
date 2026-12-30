package com.example.apartment

import com.example.BuildConfig
import com.example.auth.FirebaseRelayAuth
import com.example.auth.RelayTokenSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** This endpoint has no access to Star's conversations, memories or tool permissions. */
internal class NovaRelay(
    private val url: String = BuildConfig.AURA_RELAY_URL,
    private val tokens: RelayTokenSource = FirebaseRelayAuth(),
    private val client: OkHttpClient = http
) {
    companion object {
        private val http by lazy {
            OkHttpClient.Builder().callTimeout(40, TimeUnit.SECONDS)
                .readTimeout(35, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false).followRedirects(false).build()
        }

        fun payload(message: JSONObject): JSONObject {
            val prompt = (message.get("prompt") as String).trim()
            require(prompt.length in 1..600)
            val source = message.getJSONObject("state")
            val state = JSONObject()
            for (key in listOf("room", "station", "held", "activity")) {
                val value = source.opt(key) as? String ?: continue
                state.put(key, value.take(80))
            }
            for (key in listOf("seated", "reading", "music")) {
                state.put(key, source.opt(key) == true)
            }
            return JSONObject().put("prompt", prompt).put("state", state)
        }
    }

    suspend fun ask(message: JSONObject): JSONObject = post(message, grok = false)

    suspend fun askGrok(prompt: String): JSONObject = post(JSONObject().put("prompt", prompt), grok = true)

    private suspend fun post(message: JSONObject, grok: Boolean): JSONObject = withContext(Dispatchers.IO) {
        try {
            if (url.isBlank()) return@withContext errorReply("This build has no Aura relay address.")
            val data = if (grok) message else payload(message)
            val token = tokens.idToken()
            ensureActive()
            val request = Request.Builder().url(url.trimEnd('/') + (if (grok) "/v1/grok" else "/v1/nova"))
                .header("Authorization", "Bearer $token")
                .post(data.toString().toRequestBody("application/json".toMediaType())).build()
            val call = client.newCall(request)
            suspendCancellableCoroutine<JSONObject> { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
                    override fun onResponse(call: Call, response: Response) {
                        val result = runCatching { response.use { decode(it, grok) } }
                            .getOrElse { errorReply("The reply couldn’t be read. Try again.") }
                        continuation.resume(result)
                    }
                })
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: java.io.InterruptedIOException) {
            errorReply("The relay took too long to reply. No automatic retry.")
        } catch (_: Exception) {
            errorReply("Couldn’t reach the relay. Check your connection and Aura relay access.")
        }
    }

    private fun decode(res: Response, grok: Boolean): JSONObject {
        if (grok && !res.isSuccessful) {
            val kind = runCatching {
                JSONObject(res.peekBody(4096L).string()).optJSONObject("error")?.optString("type")
            }.getOrNull()
            return errorReply(grokError(res.code, kind))
        }
        if (!res.isSuccessful) return errorReply(when (res.code) {
            401, 403 -> "Check this phone’s relay access ID in Settings."
            429, 402 -> "Nova’s relay limit was reached. Try again later."
            503 -> "Nova isn’t configured on the relay yet. Check its OpenAI key."
            else -> "Nova couldn’t answer right now. Try again later."
        })
        val answer = JSONObject(res.body.string())
        val text = (answer.get("text") as String).trim()
        require(text.length in 1..600)
        val style = answer.optString("style").takeIf {
            it in setOf("soft", "curious", "thoughtful", "neutral", "dry", "smirk")
        } ?: "soft"
        return JSONObject().put("text", text).put("style", style)
    }

    private fun errorReply(message: String) = JSONObject().put("error", message)
}


internal fun grokError(status: Int, kind: String?): String = when (kind) {
    "xai_billing" -> "Check the xAI team’s credits and spending limit."
    "xai_key_rejected" -> "xAI rejected the relay’s API key. Check the saved key and redeploy."
    "xai_forbidden" -> "xAI denied access. Check the team and key permissions."
    "xai_model" -> "Check whether the xAI team has access to Aura’s Grok model."
    "xai_request" -> "xAI rejected Aura’s request format. Check the relay version."
    "xai_rate" -> "xAI is limiting requests. Try again later."
    "xai_incomplete" -> "Grok ran out of room to reply. Try a shorter question."
    "xai_empty" -> "Grok returned no readable text. Try again."
    "xai_transport" -> "Aura’s relay couldn’t connect to xAI. Try again later."
    "grok_unavailable" -> "Grok is unavailable at xAI. Try again later."
    "grok_not_configured" -> "The Aura relay needs its xAI key. Check the deployment."
    "daily_spend", "daily_limit", "rate_limited" -> "Aura’s relay limit was reached. Try again later."
    "relay_error" -> "Aura’s relay failed while handling Grok. Try again later."
    "auth_unavailable" -> "Aura couldn’t verify relay access. Try again later."
    else -> when (status) {
        401, 403 -> "Check this phone’s relay access ID in Settings."
        429, 402 -> "Aura’s relay limit was reached. Try again later."
        404 -> "The Grok endpoint is missing. Check the Aura relay version."
        413 -> "The group message is too long. Try a shorter one."
        else -> "Grok couldn’t answer (HTTP $status). Try again later."
    }
}
