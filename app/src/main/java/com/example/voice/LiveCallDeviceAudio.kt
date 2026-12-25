package com.example.voice

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/** Foreground, half-duplex test only. No files; releasing the owner cancels recording/playback. */
internal object LiveCallDeviceAudio {
    @SuppressLint("MissingPermission") // The screen explicitly checks RECORD_AUDIO before calling.
    suspend fun capture(finish: AtomicBoolean, generation: Long): CallAudioFrame = withContext(Dispatchers.IO) {
        val min = AudioRecord.getMinBufferSize(LIVE_PCM_HZ, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT)
        check(min > 0) { "This phone cannot record 24 kHz PCM." }
        val max = LIVE_PCM_HZ * 2 * 10
        val recorder = AudioRecord(MediaRecorder.AudioSource.MIC, LIVE_PCM_HZ,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 4800))
        val output = ByteArrayOutputStream(max)
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED) { "Microphone unavailable." }
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone unavailable." }
            val bytes = ByteArray(1920)
            val deadline = android.os.SystemClock.elapsedRealtime() + 10_000
            while (!finish.get() && output.size() < max && android.os.SystemClock.elapsedRealtime() < deadline) {
                ensureActive()
                val read = recorder.read(bytes, 0, minOf(bytes.size, max - output.size()), AudioRecord.READ_NON_BLOCKING)
                check(read >= 0 && read % 2 == 0) { "Microphone read failed." }
                if (read > 0) output.write(bytes, 0, read)
                else delay(10)
            }
            ensureActive()
            val audio = output.toByteArray()
            check(audio.size >= 4800) { "Recording too short. Try speaking for a moment." }
            CallAudioFrame(CallParticipant.USER, audio, LIVE_PCM_HZ, generation)
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }
    }

    @SuppressLint("MissingPermission")
    private fun monitor(): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(LIVE_PCM_HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        val mic = runCatching {
            AudioRecord(MediaRecorder.AudioSource.MIC, LIVE_PCM_HZ, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 9600))
        }.getOrNull() ?: return null
        return try {
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            mic
        } catch (_: Exception) {
            mic.release()
            null
        }
    }

    private fun headphones(track: AudioTrack) = when (track.routedDevice?.type) {
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET -> true
        else -> false
    }

    suspend fun play(frame: CallAudioFrame, handsFree: Boolean = false,
        notice: suspend (String) -> Unit = {}): ByteArray? = withContext(Dispatchers.IO) {
        require(frame.sampleRateHz == LIVE_PCM_HZ && frame.pcm16.isNotEmpty() && frame.pcm16.size <= LIVE_MAX_BYTES)
        val bufferSize = maxOf(frame.pcm16.size, AudioTrack.getMinBufferSize(LIVE_PCM_HZ,
            AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT))
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(LIVE_PCM_HZ)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(bufferSize).build()
        var mic: AudioRecord? = null
        try {
            check(track.state == AudioTrack.STATE_NO_STATIC_DATA || track.state == AudioTrack.STATE_INITIALIZED) {
                "Audio playback unavailable."
            }
            check(track.write(frame.pcm16, 0, frame.pcm16.size) == frame.pcm16.size) { "Playback buffer failed." }
            ensureActive()
            track.play()
            val deadline = android.os.SystemClock.elapsedRealtime() + frame.pcm16.size * 1000L / (LIVE_PCM_HZ * 2) + 2000
            val gate = SpeechGate()
            val chunk = ByteArray(960)
            var filled = 0
            var attempted = false
            val routeCheck = android.os.SystemClock.elapsedRealtime() + 120L
            while (track.playbackHeadPosition < frame.pcm16.size / 2) {
                check(android.os.SystemClock.elapsedRealtime() < deadline) { "Playback timed out." }
                if (handsFree && !attempted && android.os.SystemClock.elapsedRealtime() >= routeCheck) {
                    attempted = true
                    if (headphones(track)) mic = monitor()
                    notice(if (mic == null) "Use Jump in · headphones or mic unavailable" else "Mic on · speak to interrupt")
                }
                val input = mic
                if (input != null) {
                    if (!headphones(track)) {
                        input.release()
                        mic = null
                        notice("Use Jump in · audio route changed")
                        continue
                    }
                    val count = input.read(chunk, filled, chunk.size - filled, AudioRecord.READ_NON_BLOCKING)
                    if (count < 0) {
                        input.release()
                        mic = null
                        notice("Use Jump in · microphone unavailable")
                        continue
                    }
                    filled += count
                    if (filled == chunk.size) {
                        filled = 0
                        if (gate.feed(chunk)) {
                            track.pause()
                            notice("Recording interruption · pause to send")
                            val end = android.os.SystemClock.elapsedRealtime() + 10_000L
                            while (!gate.done && android.os.SystemClock.elapsedRealtime() < end) {
                                ensureActive()
                                val n = input.read(chunk, filled, chunk.size - filled, AudioRecord.READ_NON_BLOCKING)
                                check(n >= 0) { "Interruption recording failed." }
                                filled += n
                                if (filled == chunk.size) {
                                    gate.feed(chunk)
                                    filled = 0
                                }
                                if (n == 0) delay(10)
                            }
                            ensureActive()
                            return@withContext gate.audio()
                        }
                    }
                }
                delay(if (mic == null) 20L else 10L)
            }
            null
        } finally {
            mic?.release()
            runCatching { track.stop() }
            track.release()
        }
    }
}
