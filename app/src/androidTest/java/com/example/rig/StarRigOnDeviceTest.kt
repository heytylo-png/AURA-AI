package com.example.rig

import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.voice.VoiceEnvelope
import com.example.voice.VoiceManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Star on a real (emulated) Android: the view draws, switches outfit, follows the motion setting, and her mouth
 * follows a real voice file played through the app's VoiceManager. The frame-rate readout (Settings) is how the
 * test watches the view; on a phone the same readout gives the real numbers.
 */
@RunWith(AndroidJUnit4::class)
class StarRigOnDeviceTest {
    @get:Rule
    val rule = createComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs = StarMotionPrefs.get(app)

    @Before
    fun on() {
        prefs.setShowStats(true)
        prefs.setMotion(StarMotionPrefs.FULL)
    }

    @After
    fun off() {
        prefs.setShowStats(false)
        prefs.setMotion(StarMotionPrefs.FULL)
    }

    private fun statsText(): String? = runCatching {
        rule.onNodeWithTag("star_rig_stats", useUnmergedTree = true).fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
    }.getOrNull()

    private fun waitForStats(what: String, timeoutMs: Long = 20_000, ok: (String) -> Boolean): String {
        var last: String? = null
        rule.waitUntil(timeoutMs) {
            last = statsText()
            last?.let(ok) == true
        }
        println("$what: $last")
        return last!!
    }

    @Test
    fun drawsSwitchesOutfitAndFollowsTheMotionSetting() {
        var outfit by mutableStateOf("painter_coat")
        rule.setContent { StarRig(outfit, Modifier.height(480.dp)) }
        val first = waitForStats("painter coat") { "painter_coat" in it && "full" in it }
        // drawing (the emulator's GPU is software, so its frame rate says nothing about a phone's)
        assertTrue(first, fps(first) >= 1)

        outfit = "cardigan"
        waitForStats("after switching") { "cardigan" in it }

        prefs.setMotion(StarMotionPrefs.GENTLE)
        waitForStats("gentle") { "reduced" in it }
        prefs.setMotion(StarMotionPrefs.STILL)
        waitForStats("still") { " off" in it }

        outfit = "painter_coat"
        prefs.setMotion(StarMotionPrefs.FULL)
        waitForStats("back") { "painter_coat" in it && "full" in it }
    }

    private fun fps(s: String) = Regex("""^(\d+) fps""").find(s)!!.groupValues[1].toInt()

    /** A WAV: 0.8 s loud, 0.6 s silent, 0.8 s quiet, 0.4 s loud (a 220 Hz tone with a little vibrato). */
    private fun voiceFile(): File {
        val rate = 22050
        val parts = listOf(0.8 to 0.5, 0.6 to 0.0, 0.8 to 0.04, 0.4 to 0.5)
        val n = parts.sumOf { (it.first * rate).toInt() }
        val f = File(app.cacheDir, "rig_voice_test.wav")
        RandomAccessFile(f, "rw").use { out ->
            out.setLength(0)
            fun le32(v: Int) = out.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()))
            fun le16(v: Int) = out.write(byteArrayOf(v.toByte(), (v shr 8).toByte()))
            out.writeBytes("RIFF"); le32(36 + n * 2); out.writeBytes("WAVEfmt "); le32(16); le16(1); le16(1)
            le32(rate); le32(rate * 2); le16(2); le16(16); out.writeBytes("data"); le32(n * 2)
            val buf = java.io.ByteArrayOutputStream()
            var i = 0
            for ((secs, amp) in parts) repeat((secs * rate).toInt()) {
                val s = (amp * sin(2 * PI * 220 * i / rate + 0.3 * sin(2 * PI * 5 * i / rate)) * 32767).toInt()
                buf.write(s and 255); buf.write((s shr 8) and 255)
                i++
            }
            out.write(buf.toByteArray())
        }
        return f
    }

    @Test
    fun theVoiceFileDrivesHerMouthInTimeWithPlayback() {
        val env = VoiceEnvelope.decode(voiceFile())
        assertNotNull("decodes the voice file on the phone", env)
        env!!
        assertEquals(2.6, env.seconds, 0.05)
        fun avg(a: Double, b: Double) = env.level.slice((a * 100).toInt() until (b * 100).toInt()).average()
        println("voice level: loud %.2f, silent %.3f, quiet %.3f, loud %.2f".format(avg(0.1, 0.7), avg(0.9, 1.3), avg(1.5, 2.1), avg(2.3, 2.5)))
        assertTrue(avg(0.1, 0.7) > 0.5)
        assertTrue(avg(0.9, 1.3) < 0.04)
        assertTrue(avg(1.5, 2.1) in 0.04..0.12)

        // the engine with this level: silent closed, quiet only 'small', loud flaps
        val shared = RigAssets.shared(app.assets)
        val e = RigEngine(shared, RigAssets.pose(app.assets, "cardigan"), rng = Random(1))
        e.advanceTo(1.0, 1e9)
        val t0 = e.time + e.dt
        e.speak("Hello there, I'm Star.", env.level, VoiceEnvelope.RATE_HZ)
        val zones = Array(3) { HashSet<String>() }
        while (e.time < t0 + 2.6) {
            e.substep()
            val u = e.time - t0
            when {
                u in 0.1..0.7 -> zones[0].add(e.mouthState)
                u in 0.9..1.3 -> zones[1].add(e.mouthState)
                u in 1.5..2.1 -> zones[2].add(e.mouthState)
            }
        }
        println("mouth: loud ${zones[0]}, silent ${zones[1]}, quiet ${zones[2]}")
        assertTrue("open" in zones[0] || "oo" in zones[0])
        assertEquals(setOf("closed"), zones[1])
        assertTrue(zones[2].all { it == "small" || it == "closed" })

        // played through the app's VoiceManager: the utterance appears with a clock, then its level
        var manager: VoiceManager? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { manager = VoiceManager(app) }
        val m = manager!!
        var played = false
        InstrumentationRegistry.getInstrumentation().runOnMainSync { played = m.playAudio(voiceFile(), "Hello there, I'm Star.") }
        assertTrue(played)
        val started = System.currentTimeMillis()
        var withLevel: VoiceManager.Utterance? = null
        while (System.currentTimeMillis() - started < 3000) {
            val u = m.utterance.value
            if (u?.envelope != null) { withLevel = u; break }
            Thread.sleep(20)
        }
        assertNotNull("the voice level arrives while she speaks", withLevel)
        val p1 = withLevel!!.clock!!.invoke()!!
        Thread.sleep(300)
        val p2 = withLevel.clock!!.invoke()
        println("playback clock: %.2f s then %s s; level arrived %d ms after start".format(p1, p2, System.currentTimeMillis() - started - 300))
        assertTrue("the clock follows playback", p2 == null || p2 > p1 + 0.15)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { m.stopAll(); m.cleanup() }
        assertEquals(null, m.utterance.value)
    }
}
