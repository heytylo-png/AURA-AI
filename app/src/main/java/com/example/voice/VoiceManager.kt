package com.example.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

private const val TAG = "VoiceManager"

enum class VoiceState {
    IDLE,
    LISTENING,
    PROCESSING,
    SPEAKING
}

/** Plain-language reasons for speech-recognition errors. */
object VoiceErrors {
    /** Talk reopens the mic on silence. Manual input and Drive still report misses. */
    fun message(code: Int, handsFreeTalk: Boolean = false): String? = when (code) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
            if (handsFreeTalk) null else "Didn't catch that. Tap the mic and try again."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Voice input needs a connection right now."
        SpeechRecognizer.ERROR_AUDIO -> "The microphone couldn't record."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Aura needs microphone permission for voice input."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Voice input is busy. Try again in a moment."
        SpeechRecognizer.ERROR_CLIENT -> null
        else -> "Voice input stopped (error $code)."
    }
}

/** One pending or playing phone utterance. All transitions run on the main thread. */
internal class PhoneSpeech {
    private var active: VoiceManager.Utterance? = null

    fun queue(line: VoiceManager.Utterance): String {
        active = line
        return "aura_tts_${line.id}"
    }

    fun matching(id: String?) = active?.takeIf { id == "aura_tts_${it.id}" }

    fun finish(id: String?): Boolean = matching(id) != null && cancel()

    fun cancel(): Boolean {
        val queued = active != null
        active = null
        return queued
    }
}

class VoiceManager(private val context: Context) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private val installed = MutableStateFlow<List<String>>(emptyList())
    internal val groupVoices = installed.asStateFlow()
    private var localVoices = emptyList<android.speech.tts.Voice>()
    private var usualVoice: android.speech.tts.Voice? = null
    private var groupSelected = false
    private var completedPhoneId: String? = null
    private val choices by lazy { context.getSharedPreferences("group_voices", Context.MODE_PRIVATE) }

    internal fun voiceChoice(name: String) = choices.getString(name, null)
    internal fun chooseVoice(name: String, id: String?) {
        choices.edit().putString(name, id).apply()
    }

    private fun resetGroupVoice() {
        if (!groupSelected) return
        val saved = usualVoice
        if (saved == null || tts?.setVoice(saved) != TextToSpeech.SUCCESS) tts?.setLanguage(Locale.US)
        groupSelected = false
    }

    internal fun previewGroupVoice(name: String, text: String): Boolean {
        val engine = tts ?: return false
        if (!isTtsReady) return false
        resetGroupVoice()
        val profile = GroupSpeech.profile(name)
        val local = GroupSpeech.pick(profile, voiceChoice(name), installed.value)
        val selected = localVoices.firstOrNull { it.name == local }
        if (selected != null) {
            usualVoice = engine.voice
            groupSelected = engine.setVoice(selected) == TextToSpeech.SUCCESS
        }
        completedPhoneId = null
        return enqueueSpeech(text, if (groupSelected && localVoices.size >= 3) 1f else profile.pitch,
            profile.speed, null)
    }

    // Only the matching successful onDone can authorize the next microphone handoff.
    internal suspend fun speakGroup(name: String, text: String): Boolean {
        if (!previewGroupVoice(name, text)) return false
        val expected = "aura_tts_${utteranceIds.get()}"
        if (withTimeoutOrNull(60_000L) { voiceState.first { it == VoiceState.IDLE } } == null) {
            if (phone.matching(expected) != null) stopSpeaking()
            return false
        }
        return completedPhoneId == expected
    }

    private val _voiceState = MutableStateFlow(VoiceState.IDLE)
    val voiceState: StateFlow<VoiceState> = _voiceState.asStateFlow()

    private val _recognizedText = MutableStateFlow<String?>(null)
    val recognizedText: StateFlow<String?> = _recognizedText.asStateFlow()

    private var speechRecognizer: SpeechRecognizer? = null
    private class ListeningTurn(val onEnded: () -> Unit)
    private var listening: ListeningTurn? = null

    /**
     * What she is saying aloud right now (null when silent), for her animated mouth. A reply in the ElevenLabs
     * voice first appears without its [Utterance.envelope] and is replaced (same id) once the audio's loudness
     * has been decoded; [Utterance.clock] is where playback is (seconds), so the mouth stays on the voice.
     */
    data class Utterance(
        val id: Long,
        val text: String,
        val envelope: VoiceEnvelope? = null,
        val clock: (() -> Double?)? = null,
        val talk: Talk? = null,
    )

    /** Only attached to opt-in spoken conversations. Ordinary read-aloud stays unarmed. */
    data class Talk(val home: Boolean, val previous: String = "")

    private val _utterance = MutableStateFlow<Utterance?>(null)
    val utterance: StateFlow<Utterance?> = _utterance.asStateFlow()
    private val utteranceIds = java.util.concurrent.atomic.AtomicLong()
    private val main = Handler(Looper.getMainLooper())
    private val phone = PhoneSpeech()
    private val playerLock = Any()
    private var interruption: InterruptionSession? = null
    private var onTalkLine: ((Utterance) -> Unit)? = null
    private val _canCutIn = MutableStateFlow(false)
    internal val canCutIn = _canCutIn.asStateFlow()

    internal fun cancelInterruption() {
        interruption?.cancel()
    }

    /** Installed only while the matching Talk surface is resumed. */
    internal fun bindInterruptions(
        home: Boolean,
        eligible: () -> Boolean,
        cancelRemainder: () -> Unit,
        onSpoken: (String) -> Unit,
        unavailable: () -> Unit
    ): () -> Unit {
        cancelInterruption()
        var failed = false
        val open: (Utterance) -> Unit = opening@{ line ->
            val talk = line.talk ?: return@opening
            if (failed || talk.home != home || !eligible()) return@opening
            cancelInterruption()
            var promoted = false
            val session = InterruptionSession(
                spoken = line.text,
                previous = talk.previous,
                input = { LocalInterruptionInput.create(context) },
                later = { delay, action ->
                    val task = Runnable { action() }
                    main.postDelayed(task, delay)
                    val remove: () -> Unit = { main.removeCallbacks(task) }
                    remove
                },
                eligible = { eligible() && (promoted || _utterance.value?.id == line.id) },
                takeTurn = {
                    if (_utterance.value?.id != line.id || _voiceState.value != VoiceState.SPEAKING) {
                        false
                    } else {
                        // Cancel the queued segment before stopping the current one can wake it.
                        cancelRemainder()
                        promoted = true
                        _canCutIn.value = false
                        stopSpeaking()
                        _voiceState.value = VoiceState.LISTENING
                        true
                    }
                },
                finish = { message ->
                    interruption = null
                    _canCutIn.value = false
                    if (promoted) {
                        _voiceState.value = VoiceState.IDLE
                        if (message != null && eligible()) onSpoken(message)
                    }
                },
                listening = { _canCutIn.value = it },
                unavailable = {
                    failed = true
                    unavailable()
                }
            )
            interruption = session
            session.start()
        }
        onTalkLine = open
        return {
            if (onTalkLine === open) {
                onTalkLine = null
                cancelInterruption()
            }
        }
    }

    init {
        try {
            tts = TextToSpeech(context.applicationContext, this)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize TTS", e)
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts?.setLanguage(Locale.US)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                Log.w(TAG, "TTS Language not supported or missing data")
            } else {
                localVoices = runCatching {
                    tts?.voices.orEmpty().filter { it.locale.language == "en" && !it.isNetworkConnectionRequired &&
                        "notInstalled" !in it.features.orEmpty() }
                        .sortedWith(compareByDescending<android.speech.tts.Voice> { it.locale == Locale.US }
                            .thenByDescending { it.quality }.thenBy { it.name })
                }.getOrDefault(emptyList())
                installed.value = localVoices.map { it.name }
                isTtsReady = true
                setupUtteranceListener()
            }
        } else {
            Log.e(TAG, "TTS Initialization failed")
        }
    }

    private fun setupUtteranceListener() {
        // Binder callbacks can arrive after stop or QUEUE_FLUSH. Check ownership on
        // the same thread that handles the next keystroke, before publishing either flow.
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                main.post {
                    val line = phone.matching(utteranceId) ?: return@post
                    _voiceState.value = VoiceState.SPEAKING
                    _utterance.value = line
                    onTalkLine?.invoke(line)
                }
            }

            override fun onDone(utteranceId: String?) = finish(utteranceId, true)
            override fun onError(utteranceId: String?) = finish(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finish(utteranceId)

            private fun finish(id: String?, success: Boolean = false) {
                main.post {
                    if (!phone.finish(id)) return@post
                    if (success) completedPhoneId = id
                    interruption?.playbackEnded()
                    _utterance.value = null
                    _voiceState.value = VoiceState.IDLE
                }
            }
        })
    }

    /** Returns false if the phone's voice isn't ready (so the caller can say so). */
    fun speak(text: String, pitch: Float = 1.0f, speed: Float = 1.0f, talk: Talk? = null): Boolean {
        resetGroupVoice()
        return enqueueSpeech(text, pitch, speed, talk)
    }

    private fun enqueueSpeech(text: String, pitch: Float, speed: Float, talk: Talk?): Boolean {
        if (!isTtsReady) {
            if (_voiceState.value == VoiceState.PROCESSING) _voiceState.value = VoiceState.IDLE
            return false
        }
        stopListening()
        tts?.setPitch(pitch)
        tts?.setSpeechRate(speed)
        val utteranceId = phone.queue(Utterance(utteranceIds.incrementAndGet(), text, talk = talk))
        // An edit must be able to cancel the voice even before onStart arrives.
        _utterance.value = null
        _voiceState.value = VoiceState.PROCESSING
        if (tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId) != TextToSpeech.SUCCESS) {
            phone.finish(utteranceId)
            _voiceState.value = VoiceState.IDLE
            return false
        }
        return true
    }

    private var player: android.media.MediaPlayer? = null
    /** The downloaded reply being played; deleted as soon as playback ends (audit 02, F-05). */
    private var playingFile: java.io.File? = null

    private fun releasePlayer() {
        synchronized(playerLock) {
            player?.let { runCatching { it.stop() }; it.release() }
            player = null
        }
        playingFile?.delete()
        playingFile = null
        if (_utterance.value?.clock != null) _utterance.value = null
    }

    private fun finishPlayback(completed: android.media.MediaPlayer) {
        if (player !== completed) return
        interruption?.playbackEnded()
        releasePlayer()
        _voiceState.value = VoiceState.IDLE
    }

    /** Where the reply being played is (seconds), or null when nothing plays. Safe from any thread. */
    private fun playbackSeconds(mp: android.media.MediaPlayer): Double? = synchronized(playerLock) {
        if (player !== mp) null else runCatching { mp.currentPosition / 1000.0 }.getOrNull()
    }

    /**
     * Plays a downloaded reply (ElevenLabs voice). [text] is what it says (for her mouth). Returns false if the
     * file can't be played.
     */
    fun playAudio(file: java.io.File, text: String = "", talk: Talk? = null): Boolean {
        stopSpeaking()
        stopListening()
        playingFile = file
        return try {
            val mp = android.media.MediaPlayer().apply {
                // Make a failed prepare releasable by the same cleanup path.
                synchronized(playerLock) { player = this }
                setDataSource(file.absolutePath)
                setOnCompletionListener { finishPlayback(it) }
                setOnErrorListener { mp, _, _ -> finishPlayback(mp); true }
                prepare()
            }
            mp.start()
            _voiceState.value = VoiceState.SPEAKING
            val id = utteranceIds.incrementAndGet()
            val clock = { playbackSeconds(mp) }
            val playing = Utterance(id, text, null, clock, talk)
            _utterance.value = playing
            onTalkLine?.invoke(playing)
            // her mouth follows the real voice once its loudness is known (a moment after playback starts)
            Thread({
                val env = VoiceEnvelope.decode(file)
                if (env != null) _utterance.compareAndSet(playing, playing.copy(envelope = env))
            }, "VoiceEnvelope").apply { isDaemon = true }.start()
            true
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't play reply audio", e)
            releasePlayer()
            _voiceState.value = VoiceState.IDLE
            false
        }
    }

    fun stopSpeaking() {
        interruption?.playbackEnded()
        val cancelled = phone.cancel()
        releasePlayer()
        if (cancelled || tts?.isSpeaking == true) {
            tts?.stop()
        }
        _utterance.value = null
        if (cancelled || _voiceState.value == VoiceState.SPEAKING) {
            _voiceState.value = VoiceState.IDLE
        }
    }

    /** Shown while an ElevenLabs reply is being fetched; tapping stop cancels it. */
    fun markPreparing() {
        _voiceState.value = VoiceState.PROCESSING
    }

    /** Stops listening and speaking, whatever is happening. */
    fun stopAll() {
        stopListening()
        stopSpeaking()
        _voiceState.value = VoiceState.IDLE
    }

    fun startListening(
        onResult: (String) -> Unit,
        onPartial: (String) -> Unit = {},
        onError: (String) -> Unit = {},
        /** Silence (ms) the recognizer should wait before deciding speech ended; null = its default. Not every recognizer honours it. */
        silenceMs: Long? = null,
        onSpeechEnd: () -> Unit = {},
        onMicReady: () -> Unit = {},
        onConfidence: (Float?) -> Unit = {},
        /** Called when the recognizer hears speech start. */
        onSpeechStart: () -> Unit = {},
        handsFreeTalk: Boolean = false,
        onRecognitionIssue: (String) -> Unit = {},
        /** Called when the recognizer ends without a result (any error, including the user stopping it). */
        onEnded: () -> Unit = {}
    ) {
        stopSpeaking()
        stopListening()
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            Log.w(TAG, "Speech recognition not available on this device")
            onError("Voice input isn't available on this phone.")
            onEnded()
            return
        }

        val turn = ListeningTurn(onEnded)
        listening = turn
        // The user can type before the recognizer reports that it is ready.
        _voiceState.value = VoiceState.LISTENING
        try {
            if (speechRecognizer == null) {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context)
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                silenceMs?.let {
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, it)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, it)
                }
            }

            speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (listening !== turn) return
                    _voiceState.value = VoiceState.LISTENING
                    onMicReady()
                }

                override fun onBeginningOfSpeech() {
                    if (listening !== turn) return
                    _voiceState.value = VoiceState.LISTENING
                    onSpeechStart()
                }

                override fun onRmsChanged(rmsdB: Float) {}

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    if (listening !== turn) return
                    _voiceState.value = VoiceState.PROCESSING
                    onSpeechEnd()
                }

                override fun onError(error: Int) {
                    if (listening !== turn) return
                    listening = null
                    Log.e(TAG, "SpeechRecognizer error: $error")
                    _voiceState.value = VoiceState.IDLE
                    onRecognitionIssue(when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH -> "No words recognized"
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected"
                        else -> VoiceErrors.message(error) ?: "Recognition cancelled"
                    })
                    VoiceErrors.message(error, handsFreeTalk)?.let(onError)
                    onEnded()
                }

                override fun onResults(results: Bundle?) {
                    if (listening !== turn) return
                    listening = null
                    _voiceState.value = VoiceState.IDLE
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull()
                    if (!spoken.isNullOrBlank()) {
                        _recognizedText.value = spoken
                        onConfidence(results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                            ?.firstOrNull()?.takeIf { it in 0f..1f })
                        onResult(spoken)
                    } else {
                        onRecognitionIssue("Empty transcript")
                        onEnded()
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (listening !== turn) return
                    val partialMatches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val text = partialMatches?.firstOrNull()
                    if (!text.isNullOrBlank()) {
                        _recognizedText.value = text
                        onPartial(text)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            if (listening !== turn) return
            listening = null
            Log.e(TAG, "Failed to start SpeechRecognizer", e)
            _voiceState.value = VoiceState.IDLE
            onError("Voice input couldn't start.")
            onEnded()
        }
    }

    /** Stops recording but keeps what was heard: the recognizer still delivers its result (push-to-talk release). */
    fun finishListening() {
        try {
            speechRecognizer?.stopListening()
        } catch (e: Exception) {
            Log.w(TAG, "finishListening failed", e)
        }
    }

    fun stopListening() {
        cancelInterruption()
        val turn = listening ?: return
        listening = null
        val old = speechRecognizer
        speechRecognizer = null
        // A cancelled recognizer can still deliver a queued result. Never give
        // that instance the listener belonging to the next turn.
        try {
            old?.cancel()
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping recognizer", e)
        } finally {
            old?.destroy()
        }
        _voiceState.value = VoiceState.IDLE
        turn.onEnded()
    }

    fun cleanup() {
        onTalkLine = null
        cancelInterruption()
        listening = null
        stopSpeaking()
        tts?.shutdown()
        speechRecognizer?.destroy()
        speechRecognizer = null
    }
}
