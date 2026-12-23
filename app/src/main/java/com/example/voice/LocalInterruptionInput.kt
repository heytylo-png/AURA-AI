package com.example.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/** During playback never fall back to the default, potentially network-based recognizer. */
internal class LocalInterruptionInput private constructor(
    private val recognizer: SpeechRecognizer
) : InterruptionSession.Input {
    override fun listen(ready: () -> Unit, partial: (String) -> Unit, result: (String?, Boolean) -> Unit) {
        fun best(bundle: Bundle?) =
            bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onPartialResults(partialResults: Bundle?) { best(partialResults)?.let(partial) }
            override fun onResults(results: Bundle?) { result(best(results), true) }
            override fun onError(error: Int) {
                result(null, error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                    error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
            }
            override fun onReadyForSpeech(params: Bundle?) = ready()
            override fun onBeginningOfSpeech() = ready()
            override fun onEndOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        recognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        })
    }

    override fun close() {
        runCatching { recognizer.cancel() }
        runCatching { recognizer.destroy() }
    }

    companion object {
        fun supported(context: Context): Boolean = Build.VERSION.SDK_INT >= 31 &&
            Locale.getDefault().language == "en" &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)

        fun create(context: Context): LocalInterruptionInput? {
            if (Build.VERSION.SDK_INT < 31 || !supported(context) ||
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
            ) return null
            return LocalInterruptionInput(SpeechRecognizer.createOnDeviceSpeechRecognizer(context))
        }
    }
}
