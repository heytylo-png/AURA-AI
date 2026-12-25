package com.example.voice

import java.io.ByteArrayOutputStream

/** Local energy gate, 20 ms of mono 24 kHz PCM16 per frame. Does not identify a speaker. */
internal class SpeechGate {
    private val lead = ArrayDeque<ByteArray>()
    private val clip = ByteArrayOutputStream()
    private var loud = 0
    private var quiet = 0
    private var active = false
    val done get() = active && (quiet >= 40 || clip.size() >= 480_000)

    fun feed(frame: ByteArray): Boolean {
        require(frame.size == 960)
        if (done) return false
        var power = 0L
        for (i in frame.indices step 2) {
            val sample = (frame[i].toInt() and 255) or (frame[i + 1].toInt() shl 8)
            power += sample.toLong() * sample
        }
        if (active) {
            clip.write(frame)
            quiet = if (power < 480L * 400 * 400) quiet + 1 else 0
            return false
        }
        lead.addLast(frame.copyOf())
        if (lead.size > 18) lead.removeFirst()
        loud = if (power >= 480L * 900 * 900) loud + 1 else 0
        if (loud < 8) return false
        active = true
        for (part in lead) clip.write(part)
        lead.clear()
        return true
    }

    fun audio(): ByteArray {
        check(active)
        return clip.toByteArray()
    }
}
