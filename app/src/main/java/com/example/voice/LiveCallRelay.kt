package com.example.voice

import android.util.Base64
import com.example.BuildConfig
import com.example.auth.FirebaseRelayAuth
import com.example.auth.RelayTokenSource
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val LIVE_PCM_HZ = 24_000
internal const val LIVE_MAX_BYTES = LIVE_PCM_HZ * 2 * 15

internal data class LiveAudioReply(val frame: CallAudioFrame, val transcript: String)
internal data class LiveAudioObservation(val transcript: String, val sound: String)

/** A lossless wrapper around the same PCM passed to Realtime, for Star's existing audio listener. */
internal fun pcmWave(pcm: ByteArray): ByteArray {
    require(pcm.isNotEmpty() && pcm.size % 2 == 0 && pcm.size <= LIVE_MAX_BYTES)
    return ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray(Charsets.US_ASCII)); putInt(36 + pcm.size)
        put("WAVEfmt ".toByteArray(Charsets.US_ASCII)); putInt(16)
        putShort(1); putShort(1); putInt(LIVE_PCM_HZ); putInt(LIVE_PCM_HZ * 2)
        putShort(2); putShort(16)
        put("data".toByteArray(Charsets.US_ASCII)); putInt(pcm.size); put(pcm)
    }.array()
}

/** Uses Aura's authenticated relay. Keys stay on the server; calls are cancellable and never retried. */
internal class LiveCallRelay(
    private val url: String = BuildConfig.AURA_RELAY_URL,
    private val tokens: RelayTokenSource = FirebaseRelayAuth(),
    private val http: OkHttpClient = client,
    private val recent: () -> String = { "" }
) : LiveAudioGateway {
    companion object {
        private val client by lazy {
            OkHttpClient.Builder().callTimeout(40, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false).build()
        }
    }

    suspend fun checkAvailable() {
        check(request("/v1/live-audio/status", null).optBoolean("enabled")) { "Live audio is disabled on the relay." }
    }

    override suspend fun nova(frame: CallAudioFrame): LiveAudioReply {
        require(frame.source != CallParticipant.NOVA && frame.sampleRateHz == LIVE_PCM_HZ)
        require(frame.pcm16.size in 4800..LIVE_MAX_BYTES && frame.pcm16.size % 2 == 0)
        val data = JSONObject().put("source", if (frame.source == CallParticipant.STAR) "star" else "user")
            .put("sampleRateHz", LIVE_PCM_HZ).put("audio", b64(frame.pcm16))
        data.put("recent", recent().takeLast(1800).trimStart { it.isLowSurrogate() })
        return decode(request("/v1/live-audio/nova", data), CallParticipant.NOVA, frame.generation)
    }

    override suspend fun listen(frame: CallAudioFrame): LiveAudioObservation {
        require(frame.source == CallParticipant.NOVA && frame.sampleRateHz == LIVE_PCM_HZ)
        val reply = request("/v1/listen", JSONObject().put("format", "wav").put("audio", b64(pcmWave(frame.pcm16))))
        val sound = reply.optString("sound").take(1200).trim()
        val words = reply.optString("transcript").take(1200).trim()
        check(sound.isNotEmpty() || words.isNotEmpty()) { "Audio listener returned no observation." }
        return LiveAudioObservation(words, sound)
    }

    override suspend fun speakStar(text: String, generation: Long): LiveAudioReply {
        require(text.length in 1..200)
        return decode(request("/v1/live-audio/star-speech", JSONObject().put("text", text)), CallParticipant.STAR, generation)
    }

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun decode(data: JSONObject, source: CallParticipant, generation: Long): LiveAudioReply {
        require(data.getString("source") == if (source == CallParticipant.NOVA) "nova" else "star")
        require(data.getInt("sampleRateHz") == LIVE_PCM_HZ)
        val encoded = data.getString("audio")
        require(encoded.length <= (LIVE_MAX_BYTES + 2) / 3 * 4)
        val bytes = Base64.decode(encoded, Base64.DEFAULT)
        require(bytes.isNotEmpty() && bytes.size <= LIVE_MAX_BYTES && bytes.size % 2 == 0)
        return LiveAudioReply(CallAudioFrame(source, bytes, LIVE_PCM_HZ, generation),
            data.optString("transcript").take(600))
    }

    private suspend fun request(path: String, data: JSONObject?): JSONObject = withContext(Dispatchers.IO) {
        check(url.startsWith("https://")) { "This build has no configured audio relay." }
        val token = tokens.idToken()
        ensureActive()
        val builder = Request.Builder().url(url.trimEnd('/') + path).header("Authorization", "Bearer $token")
        val req = if (data == null) builder.get().build() else
            builder.post(data.toString().toRequestBody("application/json".toMediaType())).build()
        val call = http.newCall(req)
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    cont.resumeWithException(IOException("Audio relay connection failed."))
                }
                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use { res ->
                            check(res.isSuccessful) {
                                when (res.code) {
                                    401, 403 -> "Check the relay access ID in Settings."
                                    429 -> liveLimitMessage(path, runCatching {
                                        JSONObject(res.peekBody(4096L).string())
                                            .optJSONObject("error")?.optString("type")
                                    }.getOrNull())
                                    503, 404 -> "Live audio is not enabled on this relay."
                                    else -> "Audio relay returned an error (${res.code})."
                                }
                            }
                            val source = res.body.source()
                            check(!source.request(1_000_001L)) { "Audio response too large." }
                            JSONObject(source.readUtf8())
                        }
                    }
                    result.fold({ cont.resume(it) }, { cont.resumeWithException(it) })
                }
            })
        }
    }
}

/** Quota dates are UTC on the relay. Use the phone's zone for the next reset. */
internal fun liveLimitMessage(
    path: String,
    type: String?,
    now: Long = System.currentTimeMillis(),
    zone: java.util.TimeZone = java.util.TimeZone.getDefault()
): String {
    val next = (now / 86_400_000L + 1) * 86_400_000L
    val local = java.text.SimpleDateFormat("MMM d, h:mm a z", java.util.Locale.US).apply {
        timeZone = zone
    }.format(java.util.Date(next))
    val name = when (path) {
        "/v1/live-audio/nova" -> "Nova audio"
        "/v1/live-audio/star-speech" -> "Star voice"
        "/v1/listen" -> "Audio listener"
        else -> "Audio"
    }
    return when (type) {
        "rate_limited" -> {
            val pool = if (path == "/v1/live-audio/star-speech") "speech" else "media"
            "$name reached the shared $pool rate limit. Wait a full minute before trying again."
        }
        "daily_limit" -> "$name daily request limit reached. Resets $local (midnight UTC)."
        "daily_spend" -> "This request would exceed the relay’s daily spending cap. Resets $local (midnight UTC)."
        else -> "$name request limited (429). No reset time supplied. Check relay usage before retrying."
    }
}
