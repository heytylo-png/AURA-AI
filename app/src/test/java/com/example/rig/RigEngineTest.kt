package com.example.rig

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

/**
 * The app's rig engine against the Python renderer that made the approved previews.
 *
 * golden_<outfit>.json holds render_rig.py's preview motion (fixed schedules, no randomness) per frame at 30 fps:
 * every hair, accessory and cloth spring, the torso and the head. The engine replays the same cases and must
 * land on the same numbers. The rest checks what can't be replayed (live randomness): ranges, reduced motion,
 * preset and level switching without jumps, blinks waiting while she talks, and the voice-driven mouth.
 */
@RunWith(RobolectricTestRunner::class)
class RigEngineTest {
    /** Tests step through every substep (the app itself skips ahead after a long pause). */
    private val ALL = 1e9
    private val assets = ApplicationProvider.getApplicationContext<Context>().assets
    private val shared = RigAssets.shared(assets)
    private val outfits = listOf("painter_coat", "cardigan")

    @Test fun attentionSettlesWithoutWhippingTheFringe() {
        for (outfit in outfits) {
            val pose = RigAssets.pose(assets, outfit)
            val star = RigEngine(shared, pose, live = false)
            val idle = RigEngine(shared, pose, live = false)
            val bangs = star.pieceIds.first { it.contains("bangs") }
            var peak = 0.0
            var glance = 0.0
            for (frame in 0..210) {
                val t = frame / 60.0
                star.attention = if (frame < 120) StarAttention.TYPING else StarAttention.THINKING
                star.advanceTo(t)
                idle.advanceTo(t)
                glance = max(glance, star.glanceDown)
                if (frame == 110) assertTrue(star.glanceDown < 0.1)
                if (frame == 120) assertTrue(star.headRoll > idle.headRoll)
                val swing = listOf("main", "tip").sumOf { part ->
                    abs(star.angle(bangs, part) - idle.angle(bangs, part))
                }
                peak = max(peak, swing)
            }
            assertTrue("extra fringe rotation in $outfit was $peak degrees", peak < 9.0)
            assertTrue(glance in 2.0..3.2)
            assertTrue(star.browLift in 3.9..4.0)
            assertTrue(star.headRoll < idle.headRoll)
            val next = RigEngine(shared, RigAssets.pose(assets, outfits.first { it != outfit }))
            next.continueFrom(star)
            assertEquals(star.browLift, next.browLift, 1e-8)
            assertEquals(star.headRoll, next.headRoll, 1e-8)
        }
    }

    @Test fun accessibilityLevelsSuppressChatExpressions() {
        for (level in listOf("off", "reduced")) {
            val star = RigEngine(shared, RigAssets.pose(assets, "cardigan"), level = level)
            star.attention = StarAttention.TYPING
            star.advanceTo(0.7, ALL)
            assertEquals(0.0, star.browLift, 0.0)
            assertEquals(0.0, star.glanceDown, 0.0)
        }
    }

    @Test fun replyToneUsesTagsAndRespectsSeriousContext() {
        assertEquals(StarAttention.AMUSED, ReplyFace.choose("", "Well played.", null))
        assertEquals(StarAttention.AMUSED, ReplyFace.choose("", "Done.", "smug"))
        assertEquals(StarAttention.CURIOUS, ReplyFace.choose("", "What made you choose it?", null))
        assertEquals(StarAttention.SKEPTICAL, ReplyFace.choose("", "I’m not convinced.", null))
        assertEquals(StarAttention.CONCERNED, ReplyFace.choose("I'm in hospital", "Are you sure?", "smug"))
        assertEquals(StarAttention.THINKING, ReplyFace.choose("", "One idea.", "thoughtful"))
        assertEquals(StarAttention.IDLE, ReplyFace.choose("", "File saved.", null))
    }

    @Test fun faceTransitionsRespectBlinksAndSpeech() {
        for (outfit in outfits) {
            val rig = RigEngine(shared, RigAssets.pose(assets, outfit), live = false)
            fun hold(face: StarAttention) {
                rig.attention = face
                rig.advanceTo(rig.time + 0.65, ALL)
            }
            hold(StarAttention.THINKING)
            if (rig.eyeState == "open") assertTrue(rig.glanceDown < -2.0)
            hold(StarAttention.CURIOUS)
            if (rig.eyeState == "open") assertTrue(rig.lidLift > 2.0)
            hold(StarAttention.SKEPTICAL)
            if (rig.eyeState == "open") assertTrue(rig.lidLift < -2.0)
            hold(StarAttention.CONCERNED)
            assertTrue(rig.innerBrow > 4.0)
            hold(StarAttention.AMUSED)
            assertTrue(rig.smile > 4.0)
            rig.speak("Well played, you got me.")
            rig.advanceTo(rig.time + 0.1, ALL)
            assertEquals(0.0, rig.smile, 0.0)
        }
    }

    @Test fun gesturesRequireDirectCuesAndRespectSeriousContext() {
        assertEquals(StarAttention.NOD, ReplyFace.choose("", "**Yes**, that's it.", null))
        assertEquals(StarAttention.SHAKE, ReplyFace.choose("", "Absolutely not.", null))
        assertEquals(StarAttention.SHRUG, ReplyFace.choose("", "I’m not sure.", null))
        assertEquals(StarAttention.CONCERNED, ReplyFace.choose("I'm in hospital", "Yes.", null))
        assertEquals(StarAttention.IDLE, ReplyFace.choose("", "She said yes.", null))
        assertEquals(StarAttention.IDLE, ReplyFace.choose("", "No problem.", null))
    }

    @Test fun gesturesSettleAndCanBeInterruptedOnBothOutfits() {
        for (outfit in outfits) {
            val pose = RigAssets.pose(assets, outfit)
            val rig = RigEngine(shared, pose, live = false)
            val idle = RigEngine(shared, pose, live = false)
            fun sample(t: Double) {
                rig.advanceTo(t, ALL)
                idle.advanceTo(t, ALL)
            }
            rig.attention = StarAttention.NOD
            sample(0.43)
            assertTrue(rig.headY - idle.headY > 6.0)
            sample(1.5)
            assertTrue(abs(rig.headY - idle.headY) < 0.1)
            rig.attention = StarAttention.SHAKE
            sample(1.95)
            assertTrue(rig.faceTurn < -7.0)
            sample(2.36)
            assertTrue(rig.faceTurn > 6.0)
            sample(3.7)
            assertTrue(abs(rig.faceTurn) < 0.1)
            rig.attention = StarAttention.SHRUG
            sample(4.36)
            val raised = rig.extra
            assertTrue(raised - idle.extra > 13.0)
            rig.attention = StarAttention.TYPING
            sample(4.38)
            assertTrue(abs(raised - rig.extra) < 3.0)
            sample(4.85)
            assertTrue(abs(rig.extra - idle.extra) < 0.1)
        }
    }

    @Test fun cutSpeechClosesOnceWithoutResumingDiscardedSounds() {
        val rig = RigEngine(shared, RigAssets.pose(assets, "cardigan"), live = false)
        rig.speak("Absolutely, it works. Here is the rest of the sentence.")
        for (i in 0..100) {
            rig.advanceTo(i / 60.0)
            if (rig.mouthState != "closed") break
        }
        assertTrue(rig.mouthState != "closed")
        rig.stopSpeaking()
        assertEquals("small", rig.mouthState)
        val cut = rig.time
        for (i in 6..80) {
            rig.advanceTo(cut + i / 60.0)
            assertEquals("closed", rig.mouthState)
        }
    }

    @Test fun gestureSuffixNeverLeaksWhileStreaming() {
        val suffix = "<<gesture:skeptical,shake,smirk>>"
        for (n in 1..suffix.length) {
            assertEquals("Well played.", GestureTag.strip("Well played. " + suffix.take(n)))
        }
        assertEquals(listOf(StarAttention.SKEPTICAL, StarAttention.SHAKE, StarAttention.AMUSED),
            GestureTag.read("Well played. $suffix"))
        assertEquals("Hello", GestureTag.strip("Hello <<gesture:bad>>"))
        assertTrue(GestureTag.read("<<gesture:nod,unknown>>").isEmpty())
        assertTrue(GestureTag.read("<<gesture:nod,shake,nod,shake>>").isEmpty())
        assertEquals("One < two", GestureTag.strip("One < two"))
    }

    @Test fun sequenceResumesFromElapsedTimeAndSeriousContextWins() {
        val steps = GestureTag.read("<<gesture:skeptical,shake,smirk>>")
        val cue = ReplyFace.plan(1, 2, "", "Nice try.", null, steps, 100)
        assertEquals(StarAttention.SKEPTICAL, cue.frame(100)?.first)
        assertEquals(StarAttention.SHAKE, cue.frame(1350)?.first)
        assertEquals(StarAttention.AMUSED, cue.frame(3150)?.first)
        assertTrue(cue.frame(4400) == null)
        val serious = ReplyFace.plan(1, 2, "I'm in hospital", "Okay.", null, steps, 100)
        assertEquals(listOf(StarAttention.CONCERNED), serious.sequence)
        assertEquals(StarAttention.NOD, ReplyFace.choose("", "Well, yes.", null))
        assertEquals(StarAttention.SHRUG, ReplyFace.choose("", "Honestly, I'm not sure.", null))
    }

    private fun golden(outfit: String) =
        JSONObject(javaClass.classLoader!!.getResource("rig/golden_$outfit.json")!!.readText())

    @Test
    fun bothOutfitsLoadWithTheirOwnArtAndTheSharedEngine() {
        assertEquals(outfits, RigAssets.outfits(assets))
        for (o in outfits) {
            val pose = RigAssets.pose(assets, o)
            assertEquals(o, pose.outfit)
            for (l in pose.layers) assets.open(RigAssets.layerPath(o, l)).close()
            for (l in pose.layers.filter { it.swings }) assertTrue("${l.id} has a spring", shared.pieces.containsKey(l.id))
            RigEngine(shared, pose)            // every piece found its settings
        }
        val coat = RigAssets.pose(assets, "painter_coat").layers.map { it.id }.toSet()
        val cardigan = RigAssets.pose(assets, "cardigan").layers.map { it.id }.toSet()
        assertTrue("cardigan has its own pendant, satchel, tassels", cardigan.containsAll(listOf("acc_pendant", "acc_satchel", "acc_tassel_red")))
        assertTrue("the coat has none of them", coat.none { it.startsWith("acc_pendant") || it.startsWith("acc_satchel") })
    }

    @Test
    fun previewMotionMatchesThePythonRendererForBothOutfits() {
        for (o in outfits) {
            val g = golden(o)
            val cases = g.getJSONObject("cases")
            val step = g.getInt("substeps")
            val frames = g.getInt("seconds") * g.getInt("fps")
            for (name in cases.keys()) {
                val c = cases.getJSONObject(name)
                val tl = c.getJSONArray("timeline")
                val e = RigEngine(shared, RigAssets.pose(assets, o), live = false, rng = Random(1),
                    preset = tl.getJSONArray(0).getString(0), level = c.getString("level"))
                val pieces = c.getJSONObject("pieces")
                val body = c.getJSONObject("body")
                var worst = 0.0
                var worstAt = ""
                for (f in 0 until frames) {
                    for (j in 1 until tl.length()) {
                        val at = tl.getJSONArray(j).getDouble(1)
                        if (f * step == (at / e.dt).toLong().toInt()) e.setPreset(tl.getJSONArray(j).getString(0))
                    }
                    for (s in 0 until step) {
                        e.substep()
                        if (s == 0) {
                            fun check(what: String, want: Double, got: Double, tol: Double) {
                                val d = abs(want - got) / tol
                                if (d > worst) { worst = d; worstAt = "$what frame $f: python $want, app $got" }
                            }
                            for (id in pieces.keys()) {
                                val p = pieces.getJSONObject(id)
                                check("$id main", p.getJSONArray("main").getDouble(f), e.angle(id, "main"), 2e-3)
                                if (p.has("tip")) check("$id tip", p.getJSONArray("tip").getDouble(f), e.angle(id, "tip"), 2e-3)
                            }
                            check("lift", body.getJSONArray("lift").getDouble(f), e.lift, 1e-4)
                            check("extra", body.getJSONArray("extra").getDouble(f), e.extra, 1e-4)
                            check("roll", body.getJSONArray("roll").getDouble(f), e.roll, 1e-6)
                            check("head x", body.getJSONArray("head_x").getDouble(f), e.headX, 1e-4)
                            check("head y", body.getJSONArray("head_y").getDouble(f), e.headY, 1e-4)
                            check("head roll", body.getJSONArray("head_roll").getDouble(f), e.headRoll, 1e-6)
                        }
                    }
                }
                assertTrue("$o $name: $worstAt", worst <= 1.0)
                assertEquals(e.pieceIds.toSet(), pieces.keys().asSequence().toSet())
            }
        }
    }

    /** Largest |angle| per piece over a long live run. */
    private fun ranges(outfit: String, preset: String, level: String, seconds: Int, seed: Int): Map<String, Double> {
        val e = RigEngine(shared, RigAssets.pose(assets, outfit), live = true, rng = Random(seed), preset = preset, level = level)
        val out = HashMap<String, Double>()
        val n = (seconds / e.dt).toInt()
        repeat(n) {
            e.substep()
            if (e.time > 4) for (id in e.pieceIds) out[id] = max(out[id] ?: 0.0, abs(e.angle(id)))
        }
        return out
    }

    @Test
    fun liveMotionStaysInsideTheApprovedRanges() {
        // the owner's limits (degrees; coat cloth in px at the hem/cuff): check_rig.py LIMITS
        val limit = mapOf("pendant" to 4.0, "satchel" to 1.0, "tassel" to 10.0, "earring" to 6.0,
            "bow_loop" to 3.0, "bow_tail" to 12.0, "coat_hem" to 5.0, "coat_sleeve" to 2.0)
        for (o in outfits) for (preset in listOf("indoor_idle", "outdoor_breeze")) for (seed in 1..3) {
            val r = ranges(o, preset, "full", 120, seed)
            for ((id, v) in r) {
                val cls = shared.pieces.getValue(id).cls ?: continue
                assertTrue("$o $preset seed $seed: $id swings $v, limit ${limit[cls]}", v <= limit.getValue(cls))
            }
        }
    }

    @Test
    fun reducedMotionIsGentlerAndOffComesToRest() {
        for (o in outfits) {
            val full = ranges(o, "outdoor_breeze", "full", 90, 7)
            val reduced = ranges(o, "outdoor_breeze", "reduced", 90, 7)
            for ((id, v) in reduced) assertTrue("$o $id: reduced $v vs full ${full[id]}", v <= 0.5 * full.getValue(id) + 1e-9)

            val e = RigEngine(shared, RigAssets.pose(assets, o), rng = Random(3), preset = "outdoor_breeze")
            e.advanceTo(10.0, ALL)
            e.setLevel("off")
            e.advanceTo(30.0, ALL)
            for (id in e.pieceIds) assertEquals("$o $id at rest", 0.0, e.angle(id), 1e-3)
            assertEquals(0.0, e.lift, 1e-9)
            assertEquals("open", e.eyeState)
        }
    }

    @Test
    fun presetAndLevelChangesBlendWithoutJumps() {
        for (o in outfits) {
            val e = RigEngine(shared, RigAssets.pose(assets, o), rng = Random(11))
            val last = HashMap<String, Double>()
            val worstStep = HashMap<String, Double>()
            var frame = 0
            fun watch(until: Double) {
                while (e.time < until) {
                    e.substep()
                    if (e.substeps % 8 == 0L) {
                        frame++
                        for (id in e.pieceIds) {
                            val a = e.angle(id)
                            last[id]?.let { worstStep[id] = max(worstStep[id] ?: 0.0, abs(a - it)) }
                            last[id] = a
                        }
                    }
                }
            }
            watch(8.0); e.setPreset("outdoor_breeze")
            watch(9.0); e.setPreset("indoor_idle")      // interrupts an unfinished blend
            watch(14.0); e.setLevel("reduced")
            watch(20.0); e.setLevel("full")
            watch(30.0)
            // a frame-to-frame change never bigger than a breeze gust makes on its own
            val gust = ranges(o, "outdoor_breeze", "full", 60, 11)
            for ((id, s) in worstStep) {
                val cap = max(0.6, 0.35 * gust.getValue(id))
                assertTrue("$o $id: jumped $s in one frame (cap $cap)", s <= cap)
            }
            assertEquals(0L, e.skippedSubsteps)
        }
    }

    @Test
    fun blinksKeepTheirRhythmAndWaitWhileSheSpeaks() {
        val e = RigEngine(shared, RigAssets.pose(assets, "cardigan"), rng = Random(5))
        var blinks = 0
        var prev = "open"
        var closedRun = 0
        var longestClosed = 0
        while (e.time < 600) {
            e.substep()
            if (prev == "open" && e.eyeState != "open") blinks++
            closedRun = if (e.eyeState == "closed") closedRun + 1 else 0
            longestClosed = max(longestClosed, closedRun)
            prev = e.eyeState
        }
        val perMinute = blinks / 10.0
        assertTrue("blinks a minute $perMinute", perMinute in 10.0..20.0)
        assertTrue("fully closed for 60 ms", abs(longestClosed * e.dt - 0.06) < 0.01)

        // while she talks (and a moment after) no blink starts; then one soon after she finishes
        val s = RigEngine(shared, RigAssets.pose(assets, "cardigan"), rng = Random(9))
        s.advanceTo(3.0, ALL)
        val start = s.time
        val length = s.speak("Hello! I painted the whole wall blue today, and it looks amazing. Want to see?")
        var blinkStarts = mutableListOf<Double>()
        prev = s.eyeState
        val mouths = HashSet<String>()
        while (s.time < start + length + 3) {
            s.substep()
            if (prev == "open" && s.eyeState != "open") blinkStarts.add(s.time)
            prev = s.eyeState
            mouths.add(s.mouthState)
        }
        assertTrue("talks for a while: $length", length > 3)
        assertTrue("no blink starts while speaking: $blinkStarts", blinkStarts.none { it > start - 0.3 + 0.01 && it < start + length + 0.39 })
        assertTrue("mouth shapes $mouths", mouths.containsAll(listOf("small", "open", "closed")))
        assertTrue(mouths.all { it in setOf("closed", "small", "open", "oo", "wide") })
        assertEquals("closed", s.mouthState)
    }

    @Test
    fun theVoiceLevelDrivesTheMouth() {
        val e = RigEngine(shared, RigAssets.pose(assets, "painter_coat"), rng = Random(2))
        e.advanceTo(1.0, ALL)
        val rate = 100.0
        // 1 s loud, 0.5 s silent, 1 s quiet, 0.5 s loud
        val v = FloatArray(300) { i -> when { i < 100 -> 0.5f; i < 150 -> 0.01f; i < 250 -> 0.08f; else -> 0.6f } }
        val t0 = e.time + e.dt
        val length = e.speak("Hello there, I'm Star.", v, rate)
        assertEquals(3.0, length, 1e-9)
        val seen = Array(4) { HashSet<String>() }
        while (e.time < t0 + 3.2) {
            e.substep()
            val u = e.time - t0
            val zone = when { u < 0.98 -> 0; u in 1.02..1.48 -> 1; u in 1.52..2.48 -> 2; u in 2.52..2.98 -> 3; else -> -1 }
            if (zone >= 0) seen[zone].add(e.mouthState)
        }
        assertTrue("loud flaps ${seen[0]}", seen[0].containsAll(listOf("small", "open")))
        assertEquals("silent stays closed", setOf("closed"), seen[1])
        assertTrue("quiet opens only a little ${seen[2]}", seen[2].all { it == "small" || it == "closed" } && "small" in seen[2])
        assertTrue("loud again ${seen[3]}", "small" in seen[3])
        assertEquals("closed", e.mouthState)
    }

    @Test
    fun motionSettingAndPhoneAnimationsPickTheLevel() {
        assertEquals("full", StarMotionPrefs.level(StarMotionPrefs.FULL, systemAnimationsOff = false))
        assertEquals("reduced", StarMotionPrefs.level(StarMotionPrefs.FULL, systemAnimationsOff = true))
        assertEquals("reduced", StarMotionPrefs.level(StarMotionPrefs.GENTLE, systemAnimationsOff = false))
        assertEquals("off", StarMotionPrefs.level(StarMotionPrefs.STILL, systemAnimationsOff = true))
        for (l in listOf("full", "reduced", "off")) assertTrue(l in shared.levels)
    }

    @Test
    fun voiceLevelIsScaledToTheReplysOwnLoudness() {
        // the same speech recorded loud or soft gives the same levels; silence stays near zero
        val loud = DoubleArray(200) { if (it in 50..69) 0.0 else 0.3 + 0.1 * kotlin.math.sin(it * 0.7) }
        val soft = DoubleArray(200) { loud[it] * 0.1 }
        val a = com.example.voice.VoiceEnvelope.normalise(loud)
        val b = com.example.voice.VoiceEnvelope.normalise(soft)
        for (i in a.indices) assertEquals(a[i], b[i], 1e-5f)
        assertTrue(a.slice(50..69).all { it == 0f })
        assertTrue(a.filterIndexed { i, _ -> i !in 50..69 }.average() > 0.6)
    }

    @Test
    fun switchingOutfitKeepsHerMotionGoing() {
        val coat = RigEngine(shared, RigAssets.pose(assets, "painter_coat"), rng = Random(8), preset = "outdoor_breeze")
        coat.advanceTo(6.0, ALL)
        coat.speak("Changing into my cardigan, one second.")
        coat.advanceTo(6.5, ALL)
        val cardigan = RigEngine(shared, RigAssets.pose(assets, "cardigan"), rng = Random(8))
        cardigan.continueFrom(coat)
        assertEquals(coat.substeps, cardigan.substeps)
        assertEquals("outdoor_breeze", cardigan.presetName)
        for (id in listOf("hair_bangs_center", "hair_ahoge", "acc_earring_r", "acc_bow_tail_l")) {
            assertEquals(id, coat.angle(id), cardigan.angle(id), 1e-12)
        }
        assertEquals(0.0, cardigan.angle("acc_pendant"), 0.0)        // only she has it: starts at rest
        assertEquals(coat.lift, cardigan.lift, 1e-12)
        assertTrue(cardigan.speaking)
        // and carries on smoothly
        val before = cardigan.angle("hair_bangs_center")
        cardigan.substep()
        assertTrue(abs(cardigan.angle("hair_bangs_center") - before) < 0.2)
    }

    @Test
    fun aLongPauseSkipsAheadInsteadOfCatchingUp() {
        val e = RigEngine(shared, RigAssets.pose(assets, "cardigan"), rng = Random(4))
        e.advanceTo(2.0, ALL)
        val before = e.substeps
        e.advanceTo(3602.0)            // an hour in the background
        assertTrue("simulated at most a quarter second", e.substeps - before - e.skippedSubsteps <= (0.25 / e.dt).toLong() + 1)
        val skipped = e.skippedSubsteps
        e.advanceTo(3602.2)            // then frame by frame again: nothing more skipped
        assertEquals(skipped, e.skippedSubsteps)
        assertTrue(e.pieceIds.all { abs(e.angle(it)) < 20 })
    }

    @Test
    fun theEngineIsCheapEnoughForEveryFrame() {
        val e = RigEngine(shared, RigAssets.pose(assets, "cardigan"), rng = Random(6), preset = "outdoor_breeze")
        e.advanceTo(1.0, ALL)
        val t = System.nanoTime()
        e.advanceTo(61.0, ALL)         // a minute of motion: 14,400 substeps
        val ms = (System.nanoTime() - t) / 1e6
        println("rig engine: 60 s of cardigan motion simulated in ${"%.0f".format(ms)} ms (${"%.3f".format(ms / 1800)} ms a 30 fps frame)")
        assertTrue("60 s simulated in $ms ms", ms < 3000)
    }
}
