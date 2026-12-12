package com.example.voice

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.sqrt

/**
 * How loud a voice reply is over time, for Star's mouth: [level] holds one value per 1/[RATE_HZ] s, 0 (silence)
 * to about 1 (her loudest speech in this reply). Decoded from the audio file itself, so it needs no microphone or
 * audio-capture permission. Loudness is RMS per window, divided by the reply's 95th-percentile window, so the
 * rig's thresholds (silent below 0.04, quiet below 0.12) mean the same for loud and soft recordings.
 */
class VoiceEnvelope(val level: FloatArray) {
    val seconds get() = level.size / RATE_HZ

    companion object {
        const val RATE_HZ = 100.0

        /** Decodes [file] (MP3 from ElevenLabs, or anything MediaCodec plays). Null if it can't. Call off the main thread. */
        fun decode(file: File, maxSeconds: Double = 600.0): VoiceEnvelope? {
            val ex = MediaExtractor()
            var codec: MediaCodec? = null
            try {
                ex.setDataSource(file.absolutePath)
                val track = (0 until ex.trackCount).firstOrNull {
                    ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                } ?: return null
                ex.selectTrack(track)
                val format = ex.getTrackFormat(track)
                val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
                codec = c
                c.configure(format, null, null, 0)
                c.start()
                var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                var float = false
                val sums = ArrayList<Double>()
                val counts = ArrayList<Int>()
                var frameIndex = 0L       // sample frames seen so far
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                while (!outputDone) {
                    if (!inputDone) {
                        val i = c.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val buf = c.getInputBuffer(i)!!
                            val n = ex.readSampleData(buf, 0)
                            if (n < 0 || ex.sampleTime > maxSeconds * 1e6) {
                                c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                c.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }
                    val o = c.dequeueOutputBuffer(info, 10_000)
                    when {
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = c.outputFormat
                            rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        }
                        o >= 0 -> {
                            val buf = c.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            val window = max(1, (rate / RATE_HZ).toInt())
                            if (float) {
                                val fb = buf.asFloatBuffer()
                                while (fb.remaining() >= channels) {
                                    var v = 0.0
                                    repeat(channels) { v += fb.get() }
                                    add(sums, counts, (frameIndex++ / window).toInt(), v / channels)
                                }
                            } else {
                                val sb = buf.asShortBuffer()
                                while (sb.remaining() >= channels) {
                                    var v = 0.0
                                    repeat(channels) { v += sb.get() / 32768.0 }
                                    add(sums, counts, (frameIndex++ / window).toInt(), v / channels)
                                }
                            }
                            c.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
                if (sums.isEmpty()) return null
                val rms = DoubleArray(sums.size) { sqrt(sums[it] / max(1, counts[it])) }
                return VoiceEnvelope(normalise(rms))
            } catch (e: Exception) {
                return null
            } finally {
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                ex.release()
            }
        }

        private fun add(sums: ArrayList<Double>, counts: ArrayList<Int>, k: Int, v: Double) {
            while (sums.size <= k) { sums.add(0.0); counts.add(0) }
            sums[k] += v * v
            counts[k]++
        }

        /** RMS windows divided by the 95th percentile of the voiced ones (clipped to 0..1). */
        fun normalise(rms: DoubleArray): FloatArray {
            val voiced = rms.filter { it > 1e-4 }.sorted()
            val ref = if (voiced.isEmpty()) 1.0 else voiced[((voiced.size - 1) * 0.95).toInt()].coerceAtLeast(1e-4)
            return FloatArray(rms.size) { (rms[it] / ref).coerceIn(0.0, 1.0).toFloat() }
        }
    }
}
