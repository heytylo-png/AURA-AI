package com.example.ai

import com.example.auth.RelayTokenSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Claude asked to keep the newest message's attachments in the library under [label]. */
data class LibrarySave(val label: String, val reference: Boolean) {
    companion object {
        const val TOOL_NAME = "save_to_library"

        fun fromToolCall(call: ToolCall): LibrarySave? {
            if (call.name != TOOL_NAME) return null
            val input = runCatching { JSONObject(call.inputJson) }.getOrNull() ?: return null
            val label = input.optString("label").trim().take(com.example.data.model.MediaLibrary.MAX_LABEL)
                .takeIf { it.isNotEmpty() } ?: return null
            return LibrarySave(label, input.optBoolean("reference", true))
        }
    }
}

/** An image or video Claude asked for (with the generate_image / generate_video tools). */
sealed interface MediaRequest {
    val prompt: String

    /** [fromAttachedImage]: edit the picture attached to the message. [sticker]: transparent PNG sticker. */
    data class Image(
        override val prompt: String,
        val shape: String,
        val fromAttachedImage: Boolean = false,
        val sticker: Boolean = false
    ) : MediaRequest

    /** [fromAttachedImage]: the picture attached to the message becomes the first frame. */
    data class Video(override val prompt: String, val seconds: Int, val shape: String, val fromAttachedImage: Boolean = false) : MediaRequest

    companion object {
        const val MAX_PROMPT_CHARS = 4000
        val IMAGE_SHAPES = setOf("square", "landscape", "portrait")
        val VIDEO_SHAPES = setOf("portrait", "landscape")
        val VIDEO_SECONDS = setOf(4, 8, 12)
        /** The video sizes the relay asks for, by shape (a first frame must match exactly). */
        val VIDEO_SIZES = mapOf("portrait" to (720 to 1280), "landscape" to (1280 to 720))
        const val IMAGE_TOOL = "generate_image"
        const val VIDEO_TOOL = "generate_video"
        val TOOL_NAMES = setOf(IMAGE_TOOL, VIDEO_TOOL)

        /** Reads Claude's tool call; null if it isn't one of these tools or its fields are wrong. */
        fun fromToolCall(call: ToolCall): MediaRequest? {
            val input = runCatching { JSONObject(call.inputJson) }.getOrNull() ?: return null
            val prompt = input.optString("prompt").trim().takeIf { it.isNotEmpty() && it.length <= MAX_PROMPT_CHARS } ?: return null
            return when (call.name) {
                "generate_image" -> Image(
                    prompt,
                    input.optString("shape").takeIf { it in IMAGE_SHAPES } ?: "square",
                    fromAttachedImage = input.optBoolean("from_attached_image", false),
                    sticker = input.optBoolean("sticker", false)
                )
                "generate_video" -> {
                    val seconds = input.optString("seconds").toIntOrNull()?.takeIf { it in VIDEO_SECONDS } ?: 4
                    Video(
                        prompt, seconds, input.optString("shape").takeIf { it in VIDEO_SHAPES } ?: "portrait",
                        fromAttachedImage = input.optBoolean("from_attached_image", false)
                    )
                }
                else -> null
            }
        }
    }
}

/**
 * Creates images and videos with OpenAI, through Aura's relay (which holds the OpenAI key and fixes
 * the model, quality and limits). Every call returns a readable reason when it fails.
 */
class RelayMedia(
    private val relayUrl: String,
    private val tokens: RelayTokenSource,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        // Making an image can take a minute or two.
        .readTimeout(150, TimeUnit.SECONDS)
        .callTimeout(4, TimeUnit.MINUTES)
        .build()
) {
    companion object {
        const val CONNECTION_PROBLEM = "couldn't reach Aura's relay; check your connection and try again"
    }

    /** A video being made: [ticket] proves to the relay that it is this user's. */
    data class VideoJob(val id: String, val ticket: String)

    data class VideoStatus(val status: String, val progress: Int, val error: String?) {
        val done get() = status == "completed"
        val failed get() = status == "failed"
    }

    class MediaError(message: String) : Exception(message)

    /** A made image: JPEG, or PNG for a sticker. */
    class Made(val bytes: ByteArray, val png: Boolean)

    /** Same cap as the relay's MAX_REFERENCE_IMAGES. */
    val MAX_REFERENCES = 3

    /** Makes an image (a transparent PNG with [sticker]). */
    suspend fun generateImage(prompt: String, shape: String, sticker: Boolean = false): Result<Made> = call {
        val body = JSONObject().put("prompt", prompt).put("shape", shape).apply { if (sticker) put("sticker", true) }
        made(execute(post("/v1/image", body)))
    }

    /**
     * Edits [image] (JPEG or PNG) as [prompt] says; with [sticker], cuts it out as a transparent sticker.
     * [references] (saved pictures of a named character, at most 3) go along to keep it consistent.
     */
    suspend fun editImage(
        prompt: String,
        image: ByteArray,
        sticker: Boolean = false,
        references: List<ByteArray> = emptyList(),
        shape: String? = null
    ): Result<Made> = call {
        val body = withImage(JSONObject().put("prompt", prompt), image)
            .apply { if (sticker) put("sticker", true) }
            .apply { if (shape != null) put("shape", shape) }
            .apply {
                if (references.isNotEmpty()) put("references", org.json.JSONArray(references.take(MAX_REFERENCES).map { withImage(JSONObject(), it) }))
            }
        made(execute(post("/v1/image/edit", body)))
    }

    private fun made(res: Response): Made = res.use {
        val json = JSONObject(it.body?.string().orEmpty())
        val b64 = json.optString("image").takeIf { s -> s.isNotEmpty() } ?: throw MediaError("no image came back")
        val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
        // A sticker on a green background (the model can't make transparent ones): cut the green out here.
        if (json.optString("keyColor").isNotEmpty()) Made(StickerCutout.cut(bytes), png = true)
        else Made(bytes, json.optString("mediaType") == "image/png")
    }

    private fun withImage(body: JSONObject, image: ByteArray): JSONObject = body
        .put("image", android.util.Base64.encodeToString(image, android.util.Base64.NO_WRAP))
        .put("imageType", ClaudeRelayProvider.imageType(image))

    /**
     * Starts making a video; it takes a few minutes. [firstFrame], if given, must already be the
     * video's exact size (see ChatImages.fitExactly).
     */
    suspend fun startVideo(prompt: String, seconds: Int, shape: String, firstFrame: ByteArray? = null): Result<VideoJob> = call {
        val body = JSONObject().put("prompt", prompt).put("seconds", seconds.toString()).put("shape", shape)
            .apply { if (firstFrame != null) withImage(this, firstFrame) }
        execute(post("/v1/video", body)).use { res ->
            val json = JSONObject(res.body?.string().orEmpty())
            VideoJob(json.optString("id"), json.optString("ticket")).takeIf { it.id.isNotEmpty() && it.ticket.isNotEmpty() }
                ?: throw MediaError("the relay didn't return a video ID")
        }
    }

    suspend fun videoStatus(job: VideoJob): Result<VideoStatus> = call {
        execute(get("/v1/video/status", job)).use { res ->
            val json = JSONObject(res.body?.string().orEmpty())
            VideoStatus(
                json.optString("status"),
                json.optInt("progress").coerceIn(0, 100),
                json.optString("error").takeIf { it.isNotBlank() }
            )
        }
    }

    /** Downloads a finished video into [target]. */
    suspend fun downloadVideo(job: VideoJob, target: File): Result<Unit> = call {
        execute(get("/v1/video/content", job)).use { res ->
            val body = res.body ?: throw MediaError("no video came back")
            body.byteStream().use { input -> target.outputStream().use { input.copyTo(it) } }
            if (target.length() == 0L) throw MediaError("no video came back")
        }
    }

    /** Sends a 16 kHz mono WAV clip to the relay's listener; returns what it heard. */
    suspend fun listen(wav: ByteArray, durationMs: Long, timeline: Boolean = false): Result<com.example.data.model.ChatAudio.Heard> = call {
        val body = JSONObject()
            .put("audio", android.util.Base64.encodeToString(wav, android.util.Base64.NO_WRAP))
            .put("format", "wav")
            .apply { if (timeline) put("timeline", true).put("wordTiming", true) }
        heard(execute(post("/v1/listen", body)), durationMs, null)
    }

    /** Has Starai's ElevenLabs voice read [text], then has the listener describe it. */
    suspend fun listenToVoice(text: String): Result<com.example.data.model.ChatAudio.Heard> = call {
        val body = JSONObject().put("voiceSample", true).put("text", text)
        heard(execute(post("/v1/listen", body)), estimateSpeechMs(text), text)
    }

    private fun heard(res: Response, durationMs: Long, sampleText: String?): com.example.data.model.ChatAudio.Heard = res.use {
        val json = JSONObject(it.body?.string().orEmpty())
        val sound = json.optString("sound").trim()
        val transcript = json.optString("transcript").trim()
        if (sound.isEmpty() && transcript.isEmpty()) throw MediaError("the listener didn't say what it heard")
        val voice = json.optJSONObject("voice")?.let { v ->
            val labels = v.optJSONObject("labels")?.let { l -> l.keys().asSequence().associateWith { k -> l.optString(k) } }.orEmpty()
            com.example.data.model.ChatAudio.voiceSummary(v.optString("name"), v.optString("description"), labels)
        }.orEmpty()
        com.example.data.model.ChatAudio.Heard(
            durationMs = durationMs,
            transcript = transcript,
            sound = sound,
            voiceSample = sampleText != null,
            sampleText = sampleText.orEmpty(),
            voice = voice,
            words = json.optJSONArray("words")?.let { entries ->
                (0 until minOf(entries.length(), 400)).mapNotNull { index ->
                    val item = entries.optJSONObject(index) ?: return@mapNotNull null
                    val word = item.optString("word").trim()
                    val start = item.optLong("startMs", -1L)
                    val end = item.optLong("endMs", -1L)
                    if (word.isBlank() || start < 0 || end <= start || end > durationMs) null
                    else com.example.data.model.ChatAudio.Word(word, start, end)
                }
            }.orEmpty()
        )
    }

    /** About how long a sample takes to say (the relay doesn't return its length). */
    private fun estimateSpeechMs(text: String): Long = (text.length * 65L).coerceAtLeast(1000L)

    private suspend fun <T> call(block: suspend () -> T): Result<T> = withContext(Dispatchers.IO) {
        try {
            if (relayUrl.isBlank()) throw MediaError("the relay isn't set up in this build")
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: MediaError) {
            Result.failure(e)
        } catch (e: java.io.IOException) {
            // Network details (addresses, ports) stay out of the message, which Claude may see later.
            Result.failure(MediaError(CONNECTION_PROBLEM))
        } catch (e: Exception) {
            Result.failure(MediaError(e.message ?: e.javaClass.simpleName))
        }
    }

    private suspend fun post(path: String, body: JSONObject): Request = Request.Builder()
        .url(relayUrl.trimEnd('/') + path)
        .header("Authorization", "Bearer ${tokens.idToken()}")
        .post(body.toString().toRequestBody("application/json".toMediaType()))
        .build()

    private suspend fun get(path: String, job: VideoJob): Request = Request.Builder()
        .url((relayUrl.trimEnd('/') + path).toHttpUrl().newBuilder().addQueryParameter("id", job.id).addQueryParameter("ticket", job.ticket).build())
        .header("Authorization", "Bearer ${tokens.idToken()}")
        .get()
        .build()

    private fun execute(request: Request): Response {
        val res = client.newCall(request).execute()
        if (!res.isSuccessful) {
            val message = runCatching {
                JSONObject(res.body?.string().orEmpty()).optJSONObject("error")?.optString("message")
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP ${res.code}"
            res.close()
            throw MediaError(message)
        }
        return res
    }
}
