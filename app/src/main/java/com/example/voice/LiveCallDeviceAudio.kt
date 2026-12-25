package com.example.voice

import android.annotation.SuppressLint
import android.media.AudioAttributes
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

    suspend fun play(frame: CallAudioFrame) = withContext(Dispatchers.IO) {
        require(frame.sampleRateHz == LIVE_PCM_HZ && frame.pcm16.isNotEmpty() && frame.pcm16.size <= LIVE_MAX_BYTES)
        val bufferSize = maxOf(frame.pcm16.size, AudioTrack.getMinBufferSize(LIVE_PCM_HZ,
            AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT))
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(LIVE_PCM_HZ)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(bufferSize).build()
        try {
            check(track.state == AudioTrack.STATE_NO_STATIC_DATA || track.state == AudioTrack.STATE_INITIALIZED) {
                "Audio playback unavailable."
            }
            check(track.write(frame.pcm16, 0, frame.pcm16.size) == frame.pcm16.size) { "Playback buffer failed." }
            ensureActive()
            track.play()
            val deadline = android.os.SystemClock.elapsedRealtime() + frame.pcm16.size * 1000L / (LIVE_PCM_HZ * 2) + 2000
            while (track.playbackHeadPosition < frame.pcm16.size / 2) {
                check(android.os.SystemClock.elapsedRealtime() < deadline) { "Playback timed out." }
                delay(20)
            }
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }
}
