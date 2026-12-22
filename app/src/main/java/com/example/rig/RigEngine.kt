package com.example.rig

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/*
 * Starai's motion, as art/starai-rig/tools/render_rig.py computes it, stepped in real time.
 *
 * Every formula here is a line-for-line port of render_rig.py (named in the comments), so the phone moves her
 * exactly as the approved preview videos do: the unit tests replay the Python renderer's preview traces
 * (app/src/test/resources/rig/golden_*.json) and require the same angles. What differs is only what has to:
 * the app steps forward a substep at a time instead of computing a whole clip, picks gusts, weight shifts,
 * breaths and blinks at random while live (previews use fixed ones), and lets the preset and the motion level
 * change at any moment (each change blends in over transition_seconds, so nothing ever jumps).
 *
 * One engine for every outfit: it reads the shared settings and one outfit's pose. Switching outfit makes a
 * new engine for the new pose; the renderer cross-fades the two.
 */
class RigEngine(
    val shared: RigShared,
    val pose: RigPose,
    /** true in the app (random gusts, shifts, breaths, blinks); false replays the preview schedules */
    private val live: Boolean = true,
    private val rng: Random = Random.Default,
    preset: String = shared.defaultPreset,
    level: String = "full",
) : RigMotion {
    val dt = shared.substepSeconds

    /** Substeps done so far; the last one was at time (substeps - 1) * dt. */
    var substeps = 0L
        private set

    /** The time of the substep most recently done (seconds since the engine started). */
    val time get() = (substeps - 1).coerceAtLeast(0) * dt

    // ---------- presets and levels ----------

    private val timeline = ArrayList<Pair<String, Double>>().apply { add(preset to 0.0) }
    private val schedules = shared.presets.associate { it.name to Schedule(it.timing) }

    private var levelFrom = shared.levels.getValue(level)
    private var levelTo = levelFrom
    private var levelStart = 0.0
    var levelName = level
        private set

    /** The motion level in effect now (mid-blend after a change). */
    var currentLevel = levelFrom
        private set

    val presetName get() = timeline.last().first

    /** Switch hair-and-accessory preset (e.g. indoor_idle -> outdoor_breeze); blends over transition_seconds. */
    fun setPreset(name: String) {
        require(shared.presets.any { it.name == name }) { "no preset $name" }
        if (timeline.last().first != name) timeline.add(name to nextTime())
    }

    /** Switch motion level (full / reduced / off); every multiplier blends over transition_seconds. */
    fun setLevel(name: String) {
        val to = shared.levels.getValue(name)
        if (name == levelName) return
        levelFrom = currentLevel
        levelTo = to
        levelStart = nextTime()
        levelName = name
    }

    private fun nextTime() = substeps * dt

    // ---------- springs ----------

    private inner class Part(
        val piece: PieceSpec,
        val layer: RigLayer?,
        val tip: Boolean,
        val spring: SpringSpec,
        val lever: DoubleArray?,
    ) {
        val key = "${piece.id}:${if (tip) "tip" else "main"}"
        val omega = 2 * PI * spring.freq
        val drift = shared.drifts[key]
        val hair = layer?.id?.startsWith("hair_") == true
        val forced = layer?.parent == "head" && lever != null
        val gain = (if (piece.cls != null) shared.secondaryCouplingGain else shared.bodyCouplingGain) * piece.inertia
        val responses = shared.presets.map { it.responseFor(piece.id, piece.cls) }
        var theta = 0.0
        var vel = 0.0
        var lastTarget = 0.0

        fun r(i: Int, name: String): Double {
            val m = responses[i]
            return if (tip) m["tip_$name"] ?: if (name == "lag") (m["lag"] ?: 0.0) else 0.0 else m[name] ?: 0.0
        }

        /** render_rig.Push.__call__ */
        fun push(i: Int, t0: Double, lv: MotionLevel): Double {
            val p = shared.presets[i]
            val t = t0 - r(i, "lag")
            val amp = lv.amplitude * (if (piece.cls != null) lv.secondaryAmplitude else 1.0)
            return if (p.wind) {
                var v = 0.0
                for (w in p.waves) v += w[0] * sin(2 * PI * w[1] * t + w[2])
                v += lv.gusts * schedules.getValue(p.name).bumps(t)
                amp * r(i, "gain") * v
            } else {
                var d = 0.0
                if (drift != null) for (c in drift) d += c[0] * sin(2 * PI * c[1] * t + c[2])
                amp * (r(i, "drift") * d + r(i, "shift") * lv.shifts * schedules.getValue(p.name).bumps(t))
            }
        }
    }

    private val swingLayers = pose.layers.filter { it.swings && shared.pieces[it.id]?.static == false }
    private val parts: List<Part> = buildList {
        for (L in swingLayers) {
            val ph = shared.pieces.getValue(L.id)
            add(Part(ph, L, false, ph.spring, L.lever))
            if (ph.tipSpring != null && L.tipBend != null) add(Part(ph, L, true, ph.tipSpring, L.tipLever))
        }
        for (r in pose.cloth?.regions.orEmpty()) {
            val ph = shared.pieces.getValue(r.id)
            add(Part(ph, null, false, ph.spring, null))
        }
    }
    private val partIndex = parts.withIndex().associate { (i, p) -> p.key to i }

    /** A swinging piece's angle now (degrees; for cloth regions px). part is "main" or "tip". */
    override fun angle(piece: String, part: String): Double {
        val p = parts[partIndex["$piece:$part"] ?: return 0.0]
        if (!p.forced) return p.theta
        // A deliberate turn carries the roots with it. Add only a small delayed
        // counter-swing, independent of the long neck-to-hair lever.
        val share = when {
            !p.hair -> 1.0
            p.tip -> 0.45
            else -> 0.65
        }
        return p.theta + follow * share * currentLevel.sway
    }

    /** The ids of every piece the engine swings (hair, accessories, cloth regions). */
    val pieceIds: List<String> = parts.filter { !it.tip }.map { it.piece.id }

    // ---------- the body ----------

    private val drift = shared.drifts.getValue("body:sway")
    private var breathStart = 0.0
    private var breathPeriod = 0.0
    private var breathDepth = 0.0
    private var breathIndex = 0
    // Applied through the neck spring so hair and earrings inherit the acceleration.
    var attention = StarAttention.IDLE
        set(value) {
            if (field == value) return
            field = value
            attentionAge = 0.0
        }
    private val gesture = ReplyGesture()
    private val conversation = ConversationMotion()
    internal var readingPosition = -1
    override val lookX get() = if (eyeState == "open") conversation.lookX() * currentLevel.sway else 0.0
    override val faceTurn get() = (gesture.yaw + conversation.turn()) * currentLevel.sway
    private var attentionAge = 0.0
    private var turn = 0.0
    private var turnRate = 0.0
    private var follow = 0.0
    private var brow = 0.0
    private var glance = 0.0
    private var lids = 0.0
    private var grin = 0.0
    private var worry = 0.0
    override val lidLift get() = if (eyeState == "open") lids * currentLevel.sway else 0.0
    override val smile get() = if (speaking || mouthState != "closed") 0.0 else grin * currentLevel.sway
    override val innerBrow get() = worry * currentLevel.sway
    override val browLift get() = brow * currentLevel.sway
    override val glanceDown get() = if (eyeState == "open") glance * currentLevel.sway else 0.0

    // Deliberate turns use their own critically damped motion, separate from
    // idle acceleration. Preserve both position and speed across interruptions.
    private fun stepAttention() {
        attentionAge += dt
        gesture.step(attention, attentionAge, dt)
        conversation.step(attention, attentionAge, dt, readingPosition, speaking)
        val goal = attention.degrees + gesture.roll + conversation.roll()
        val speed = 13.0
        val delta = turn - goal
        val slope = turnRate + speed * delta
        val decay = exp(-speed * dt)
        turn = goal + (delta + slope * dt) * decay
        turnRate = (turnRate - speed * slope * dt) * decay
        val lag = (-0.06 * turnRate).coerceIn(-2.0, 2.0)
        follow += (lag - follow) * (1.0 - exp(-dt / 0.09))

        val liftPx = when (attention) {
            StarAttention.SHRUG -> 4.0 * gesture.rise
            StarAttention.SHAKE -> abs(gesture.yaw) * 0.24
            StarAttention.NOD -> 0.18 * max(0.0, gesture.dip)
            StarAttention.AMUSED -> 3.5
            StarAttention.CURIOUS -> 3.0
            StarAttention.SKEPTICAL -> 5.5
            else -> conversation.brow
        }
        brow += (liftPx - brow) * (1.0 - exp(-dt / 0.12))
        val gaze = when {
            attention == StarAttention.SHRUG && attentionAge < 0.45 -> -2.6
            attention == StarAttention.NOD -> gesture.dip * 0.17
            attention == StarAttention.CONCERNED -> 1.6
            else -> conversation.glance
        }
        glance += (gaze - glance) * (1.0 - exp(-dt / 0.085))
        val blend = 1.0 - exp(-dt / 0.14)
        val opening = when (attention) {
            StarAttention.SHAKE -> -abs(gesture.yaw) * 0.14
            StarAttention.CURIOUS -> 2.8
            StarAttention.SKEPTICAL -> -3.5
            StarAttention.AMUSED -> -1.3
            else -> conversation.lids
        }
        lids += (opening - lids) * blend
        grin += ((if (attention == StarAttention.AMUSED && !speaking) 4.6 else 0.0) - grin) * blend
        worry += ((if (attention == StarAttention.CONCERNED) 5.0 else 0.0) - worry) * blend
    }
    private val headPos = DoubleArray(3)
    private val headVel = DoubleArray(3)
    private val headAcc = DoubleArray(3)
    private val headOmega = 2 * PI * shared.headSpring.freq

    /** Torso rise at its top (px), the shoulders' extra rise (px), the lean from the hips (radians). */
    override var lift = 0.0
        private set
    override var extra = 0.0
        private set
    override var roll = 0.0
        private set

    /** The head's offset (px) and its own turn about the neck (radians). */
    override val headX get() = headPos[0] + faceTurn * 0.19
    override val headY get() = headPos[1] + innerBrow * 0.8 + (gesture.dip + conversation.dip()) * currentLevel.sway
    override val headRoll get() = headPos[2] + Math.toRadians(turn) * currentLevel.sway

    private fun nextBreath(t0: Double) {
        val b = shared.breath
        val (p, d) = if (live) {
            b.periodSeconds * (1 + rng.uniform(-1.0, 1.0) * b.periodVariation) to 1 + rng.uniform(-1.0, 1.0) * b.depthVariation
        } else {
            val r = shared.previewBreaths[breathIndex % shared.previewBreaths.size]
            r[0] to r[1]
        }
        breathIndex++
        breathStart = t0
        breathPeriod = p
        breathDepth = d
    }

    /** render_rig.breath_curve at one time */
    private fun breath(t: Double): Double {
        if (breathIndex == 0) nextBreath(0.0)
        while (t >= breathStart + breathPeriod - 1e-12) nextBreath(breathStart + breathPeriod)
        val b = shared.breath
        val ti = breathPeriod * b.inhaleShare
        val te = breathPeriod * (1 - b.inhaleShare - b.restShare)
        val tau = t - breathStart
        return when {
            tau < ti -> breathDepth * (0.5 - 0.5 * cos(PI * tau / ti))
            tau < ti + te -> breathDepth * (0.5 + 0.5 * cos(PI * (tau - ti) / te))
            else -> 0.0
        }
    }

    // ---------- blinking and talking ----------

    private class Blink(val start: Double, val steps: List<Pair<String, Double>>) {
        val end = start + steps.sumOf { it.second }
    }

    private val blinks = ArrayList<Blink>()
    private var nextBlinkAt = rng.uniform(shared.blink.firstSeconds)

    private class Segment(val t0: Double, val t1: Double, val state: String)

    private var speech: List<Segment> = emptyList()
    private var releaseUntil = -1.0
    private var speakFrom = 0.0
    private var speakUntil = -1.0
    private var voice: FloatArray? = null
    private var voiceRate = 0.0
    private var voiceClock: (() -> Double?)? = null
    private var flap: Flapper? = null

    var eyeState = "open"
        private set
    var mouthState = "closed"
        private set
    val speaking get() = time in speakFrom..speakUntil

    /** The art each state group shows now (renderer: draw a state layer only when its name is the group's state). */
    override fun state(group: String) = when (group) {
        shared.blink.group -> eyeState
        shared.talk.group -> mouthState
        else -> null
    }

    /**
     * She says [line] starting now. With [voiceLevel] (the voice's loudness 0..1, [voiceRateHz] values a second,
     * e.g. from [VoiceEnvelope]) the mouth follows the real voice: silence closed, quiet speech only 'small',
     * otherwise syllable flaps. Without it, the mouth follows the text's syllables and punctuation (as previews do).
     * Returns how long she speaks (seconds).
     */
    fun speak(line: String, voiceLevel: FloatArray? = null, voiceRateHz: Double = 0.0, clock: (() -> Double?)? = null): Double {
        releaseUntil = -1.0
        val start = nextTime()
        if (currentLevel.talk <= 0) {
            speech = emptyList(); voice = null; speakUntil = -1.0
            return 0.0
        }
        val end: Double
        if (voiceLevel != null && voiceRateHz > 0) {
            voice = voiceLevel
            voiceRate = voiceRateHz
            voiceClock = clock
            flap = Flapper(shared.talk, isHype(line), rng)
            speech = emptyList()
            // with a playback clock the voice may already be under way (its level arrived after it started)
            val into = clock?.invoke()?.coerceIn(0.0, voiceLevel.size / voiceRateHz) ?: 0.0
            end = start + voiceLevel.size / voiceRateHz - into
        } else {
            voice = null
            flap = null
            val (segs, stop) = talkSchedule(shared.talk, line, start, rng)
            speech = segs
            end = stop
        }
        speakFrom = start
        speakUntil = end
        if (!shared.talk.blinkWhileSpeaking) holdBlinks()
        return end - start
    }

    /** She stops talking now (e.g. playback was stopped). */
    fun stopSpeaking() {
        speech = emptyList(); voice = null; flap = null; voiceClock = null
        // No future syllables after a cut. An open mouth passes through small once.
        if (speaking && mouthState != "closed" && currentLevel.sway > 0.0) {
            releaseUntil = time + 0.065
        }
        speakFrom = 0.0
        speakUntil = -1.0
        mouthState = if (time < releaseUntil) "small" else "closed"
    }

    /** render_rig.simulate_all, when talk.json turns blink_while_speaking off: blinks wait while she speaks, then one soon after she finishes. */
    private fun holdBlinks() {
        val a = speakFrom
        val b = speakUntil
        val held = blinks.filter { it.start >= a - 0.3 && it.start <= b }
        blinks.removeAll { it.start >= a - 0.3 && it.start <= b + 1.6 }
        if (held.isNotEmpty()) blinks.add(Blink(b + 0.4, held[0].steps))
        blinks.sortBy { it.start }
    }

    private fun steps(): List<Pair<String, Double>> = shared.blink.steps.map { (st, r) -> st to rng.uniform(r) }

    /** render_rig.blink_schedule, one blink (or double blink) at a time */
    private fun scheduleBlinks(t: Double) {
        val iv = shared.blink
        while (nextBlinkAt < t + 1.0) {
            val at = nextBlinkAt
            val s = steps()
            val first = Blink(at, s)
            add(first)
            if (currentLevel.doubleBlinks > 0 && rng.nextDouble() < iv.doubleChance) {
                add(Blink(first.end + rng.uniform(iv.doubleGapSeconds), steps()))
            }
            val gap = exp(ln(iv.medianSeconds) + iv.spread * rng.gauss())
            nextBlinkAt += min(max(gap, iv.minSeconds), iv.maxSeconds)
        }
    }

    private fun add(bl: Blink) {
        if (!shared.talk.blinkWhileSpeaking && speakUntil >= 0) {
            val a = speakFrom
            val b = speakUntil
            if (bl.start >= a - 0.3 && bl.start <= b + 1.6) {
                if (bl.start <= b && blinks.none { abs(it.start - (b + 0.4)) < 1e-9 }) blinks.add(Blink(b + 0.4, bl.steps))
                return
            }
        }
        blinks.add(bl)
        blinks.sortBy { it.start }
    }

    /** render_rig.state_at */
    private fun eyesAt(t: Double): String {
        for (bl in blinks) {
            if (t < bl.start) break
            var u = t - bl.start
            for ((st, d) in bl.steps) {
                if (u < d) return st
                u -= d
            }
        }
        return "open"
    }

    private fun mouthAt(t: Double): String {
        if (t < releaseUntil && currentLevel.sway > 0.0) return "small"
        if (t < speakFrom || t > speakUntil) return "closed"
        val v = voice
        val f = flap
        if (v != null && f != null) {
            // where the audio really is (its own clock, so output latency doesn't put the mouth ahead of the voice)
            val pos = voiceClock?.invoke() ?: (t - speakFrom)
            val k = (pos * voiceRate).toInt()
            val level = if (k in v.indices) v[k].toDouble() else 0.0
            return f.at(t, level)
        }
        for (s in speech) if (t >= s.t0 && t < s.t1) return s.state
        return "closed"
    }

    // ---------- stepping ----------

    /** One substep (dt seconds). render_rig.simulate_all / BodyMotion / run_spring, for one index. */
    fun substep() {
        val t = substeps * dt
        val k = if (shared.transitionSeconds > 0) min(1.0, max(0.0, (t - levelStart) / shared.transitionSeconds)) else 1.0
        currentLevel = levelFrom.mix(levelTo, k * k * (3 - 2 * k))
        val lv = currentLevel
        stepAttention()

        // body: breathing and sway, then the head riding on its soft spring
        val b = breath(t) * lv.breathing
        var d = 0.0
        for (c in drift) d += c[0] * sin(2 * PI * c[1] * t + c[2])
        roll = Math.toRadians(shared.sway.rollDegrees) * lv.sway * d
        lift = shared.breath.torsoLiftPx * b
        extra = shared.breath.shoulderExtraPx * b + (gesture.rise + conversation.rise()) * 17.0 * lv.sway
        val body = pose.body
        val nx = body.neckPoint[0]
        val ny = body.neckPoint[1]
        val dxn = nx - body.hipPivot[0]
        val dyn = ny - body.hipPivot[1]
        val targets = doubleArrayOf(
            body.hipPivot[0] + cos(roll) * dxn - sin(roll) * dyn - nx,
            body.hipPivot[1] + sin(roll) * dxn + cos(roll) * dyn - ny - shared.breath.headLiftShare * lift,
            shared.sway.headRollShare * roll,
        )
        val zh = shared.headSpring.damping
        for (j in 0..2) {
            if (substeps == 0L) headPos[j] = targets[j]
            val a = headOmega * headOmega * (targets[j] - headPos[j]) - 2 * zh * headOmega * headVel[j]
            headVel[j] += a * dt
            headPos[j] += headVel[j] * dt
            headAcc[j] = a
        }

        // the swinging pieces
        pruneTimeline(t)
        val w = weights(t)
        for (p in parts) {
            var target = 0.0
            for (i in w.indices) if (w[i] > 0) target += w[i] * p.push(i, t, lv)
            p.lastTarget = target
            var acc = p.omega * p.omega * (target - p.theta) -
                2 * damping(p.spring, lv) * p.omega * p.vel
            if (p.forced && p.gain != 0.0) acc += p.gain * forcingDeg(p.layer!!.pivot!!, p.lever!!)
            p.vel += acc * dt
            p.theta += p.vel * dt
        }

        // eyes and mouth
        if (lv.blink > 0) scheduleBlinks(t) else blinks.clear()
        blinks.removeAll { it.end < t - 1.0 }
        eyeState = if (lv.blink > 0) eyesAt(t) else "open"
        mouthState = mouthAt(t)
        substeps++
    }

    /** Run substeps up to [seconds] since start. A long pause (app in the background) skips ahead instead of catching up. */
    fun advanceTo(seconds: Double, maxCatchUp: Double = 0.25) {
        val want = (seconds / dt).toLong() + 1
        if (want - substeps > (maxCatchUp / dt).toLong()) {
            val skip = want - substeps - (maxCatchUp / dt).toLong()
            skipAhead(skip)
        }
        while (substeps < want) substep()
    }

    private var skipped = 0L

    /** Moves the clock on without simulating (everything keeps its state; schedules simply carry on later). */
    private fun skipAhead(n: Long) {
        skipped += n
        substeps += n
        val t = substeps * dt
        if (nextBlinkAt < t) nextBlinkAt = t + rng.uniform(shared.blink.firstSeconds)
        for (s in schedules.values) s.skipTo(t)
    }

    /** Still (level off, its blend finished), every piece at rest, eyes open, not talking: frames stop changing. */
    val atRest: Boolean
        get() = levelName == "off" && time >= levelStart + shared.transitionSeconds &&
            parts.all { abs(it.theta) < 1e-4 && abs(it.vel) < 1e-4 } &&
            abs(headVel[0]) + abs(headVel[1]) + abs(headVel[2]) < 1e-6 &&
            eyeState == "open" && mouthState == "closed"

    /** Substeps skipped (not simulated) after long pauses; the tests check none are skipped in normal running. */
    val skippedSubsteps get() = skipped

    /**
     * Carries on from [o] (the outfit she was just wearing): same clock, preset and level blends, breath, head,
     * blinks and speech, and every spring both outfits share (hair, earrings, bow) keeps its swing. Pieces only
     * this outfit has start at rest.
     */
    fun continueFrom(o: RigEngine) {
        substeps = o.substeps
        skipped = o.skipped
        timeline.clear(); timeline.addAll(o.timeline)
        for ((name, sch) in schedules) sch.copyFrom(o.schedules.getValue(name))
        levelFrom = o.levelFrom; levelTo = o.levelTo; levelStart = o.levelStart; levelName = o.levelName
        currentLevel = o.currentLevel
        breathStart = o.breathStart; breathPeriod = o.breathPeriod; breathDepth = o.breathDepth; breathIndex = o.breathIndex
        gesture.copyFrom(o.gesture)
        conversation.copyFrom(o.conversation)
        readingPosition = o.readingPosition
        releaseUntil = o.releaseUntil
        attention = o.attention
        attentionAge = o.attentionAge
        turn = o.turn
        turnRate = o.turnRate
        follow = o.follow
        brow = o.brow
        glance = o.glance
        lids = o.lids
        grin = o.grin
        worry = o.worry
        o.headPos.copyInto(headPos); o.headVel.copyInto(headVel); o.headAcc.copyInto(headAcc)
        lift = o.lift; extra = o.extra; roll = o.roll
        val theirs = o.parts.associateBy { it.key }
        for (p in parts) theirs[p.key]?.let { p.theta = it.theta; p.vel = it.vel }
        blinks.clear(); blinks.addAll(o.blinks); nextBlinkAt = o.nextBlinkAt
        speech = o.speech; speakFrom = o.speakFrom; speakUntil = o.speakUntil
        voice = o.voice; voiceRate = o.voiceRate; voiceClock = o.voiceClock; flap = o.flap
        eyeState = o.eyeState; mouthState = o.mouthState
    }

    /** render_rig.damping */
    private fun damping(s: SpringSpec, lv: MotionLevel) = max(s.damping * lv.dampingScale, lv.minDamping)

    /** render_rig.BodyMotion.forcing, for this substep */
    private fun forcingDeg(pivot: DoubleArray, lever: DoubleArray): Double {
        val ax = headAcc[0]
        val ay = headAcc[1]
        val al = headAcc[2]
        val nx = pose.body.neckPoint[0]
        val ny = pose.body.neckPoint[1]
        val rax = ax - al * (pivot[1] - ny)
        val ray = ay + al * (pivot[0] - nx)
        val cx = lever[0]
        val cy = lever[1]
        val ang = (cy * rax - cx * ray) / (cx * cx + cy * cy) - al
        return Math.toDegrees(ang)
    }

    /** render_rig.weights: each preset's share at time t (smooth blends at each change). */
    private fun weights(t: Double): DoubleArray {
        val names = shared.presets
        val w = DoubleArray(names.size)
        w[names.indexOfFirst { it.name == timeline[0].first }] = 1.0
        for (j in 1 until timeline.size) {
            val (name, start) = timeline[j]
            if (t < start) break
            var k = if (shared.transitionSeconds > 0) min(1.0, (t - start) / shared.transitionSeconds) else 1.0
            k = k * k * (3 - 2 * k)
            for (i in w.indices) w[i] *= (1 - k)
            w[names.indexOfFirst { it.name == name }] += k
        }
        return w
    }

    /** Entries before a finished blend no longer matter (their weights are all zero): forget them. */
    private fun pruneTimeline(t: Double) {
        var keep = 0
        for (j in 1 until timeline.size) if (t >= timeline[j].second + shared.transitionSeconds) keep = j
        if (keep > 0) repeat(keep) { timeline.removeAt(0) }
    }

    /** render_rig.live_schedule (made as time goes) or a preset's preview_schedule. */
    private inner class Schedule(val spec: PushTiming) {
        private val items = ArrayList<DoubleArray>()
        private var nextAt = 0.0

        init {
            if (live) nextAt = rng.uniform(spec.everySeconds) * 0.5 else items.addAll(spec.preview)
        }

        fun copyFrom(o: Schedule) {
            items.clear(); items.addAll(o.items); nextAt = o.nextAt
        }

        fun skipTo(t: Double) {
            if (live && nextAt < t) nextAt = t + rng.uniform(spec.everySeconds) * 0.5
        }

        fun bumps(t: Double): Double {
            if (live) {
                while (nextAt < t + 3.0) {
                    var s = rng.uniform(spec.strength)
                    if (spec.eitherDirection) s *= if (rng.nextBoolean()) 1.0 else -1.0
                    items.add(doubleArrayOf(nextAt, s))
                    nextAt += rng.uniform(spec.everySeconds)
                }
                items.removeAll { it[0] < t - 3.0 }
            }
            var v = 0.0
            for (it in items) {
                val u = (t - it[0]) / spec.width
                if (abs(u) < 8) v += it[1] * exp(-u * u)
            }
            return v
        }
    }

    companion object {
        /** render_rig.is_hype */
        fun isHype(text: String): Boolean {
            val bangs = text.count { it == '!' }
            return bangs >= 2 || (bangs == 1 && Regex("\\b[A-Z]{3,}\\b").containsMatchIn(text))
        }

        /** render_rig.syllables */
        fun syllables(word: String): Int {
            val w = word.lowercase()
            var n = Regex("[aeiouy]+").findAll(w).count()
            if (w.endsWith("e") && n > 1 && !w.endsWith("le") && !w.endsWith("ee")) n--
            return max(1, n)
        }

        private val TOKENS = Regex("[A-Za-z']+|[,;:]|[.!?]+")

        /** render_rig.talk_schedule: syllable flaps and punctuation pauses for one line without a voice level. */
        private fun talkSchedule(spec: TalkSpec, line: String, start: Double, rng: Random): Pair<List<Segment>, Double> {
            val out = ArrayList<Segment>()
            var t = start
            val hype = isHype(line)
            for (m in TOKENS.findAll(line)) {
                val tok = m.value
                if (tok == "," || tok == ";" || tok == ":") {
                    t += rng.uniform(spec.commaPause); continue
                }
                if (tok.all { it == '.' || it == '!' || it == '?' }) {
                    t += rng.uniform(spec.stopPause); continue
                }
                repeat(syllables(tok)) {
                    var peak = spec.peak
                    val roll = rng.nextDouble()
                    if (hype && rng.nextDouble() < spec.wideHypeChance) peak = "wide" else if (roll < spec.ooChance) peak = "oo"
                    for (s in spec.syllable) {
                        val d = rng.uniform(spec.stepSeconds)
                        val st = if (s == "PEAK") peak else s
                        if (st != "closed") out.add(Segment(t, t + d, st))
                        t += d
                    }
                }
            }
            return out to t
        }

        /** render_rig.mouth_states for one frame index (used by the tests to compare with Python's frame rounding). */
        fun frameOf(t: Double, fps: Int) = ceil(t * fps).toInt()
    }

    /**
     * Syllable flaps driven by a real voice level: the same steps (small -> peak -> small -> closed, 90-120 ms
     * each, peak now and then 'oo', on excited lines sometimes 'wide'), with silence holding the mouth closed
     * (and the next sound starting a fresh syllable) and quiet speech opening it only to 'small'.
     */
    private class Flapper(val spec: TalkSpec, val hype: Boolean, val rng: Random) {
        private var step = 0
        private var stepEnd = -1.0
        private var peak = spec.peak
        private var started = false

        private fun newPeak() {
            peak = spec.peak
            val roll = rng.nextDouble()
            if (hype && rng.nextDouble() < spec.wideHypeChance) peak = "wide" else if (roll < spec.ooChance) peak = "oo"
        }

        fun at(t: Double, level: Double): String {
            if (level < spec.silentBelow) {
                started = false
                return "closed"
            }
            if (!started) {
                started = true
                step = 0
                stepEnd = t + rng.uniform(spec.stepSeconds)
                newPeak()
            }
            while (t >= stepEnd) {
                step = (step + 1) % spec.syllable.size
                if (step == 0) newPeak()
                stepEnd += rng.uniform(spec.stepSeconds)
            }
            val s = spec.syllable[step].let { if (it == "PEAK") peak else it }
            return if (level < spec.quietBelow && s != "closed") "small" else s
        }
    }
}

internal fun Random.uniform(a: Double, b: Double) = a + (b - a) * nextDouble()
internal fun Random.uniform(r: DoubleArray) = uniform(r[0], r[1])

internal fun Random.gauss(): Double {
    // Box-Muller (Python's random.gauss is a different generator; only the distribution has to match live)
    var u = nextDouble()
    while (u <= 1e-300) u = nextDouble()
    return sqrt(-2.0 * ln(u)) * cos(2 * PI * nextDouble())
}

enum class StarAttention(val degrees: Double) {
    IDLE(0.0), LISTENING(-1.5), SPEAKING(-0.8), TYPING(3.5), THINKING(-4.0), REPLYING(1.5),
    AMUSED(-2.0), CURIOUS(4.5), SKEPTICAL(-3.0), CONCERNED(1.0), NOD(0.0), SHAKE(0.0), SHRUG(0.0);

    companion object {
        fun from(voiceBusy: Boolean, generating: Boolean, streaming: Boolean, typing: Boolean) = when {
            voiceBusy -> IDLE
            generating && streaming -> REPLYING
            generating -> THINKING
            typing -> TYPING
            else -> IDLE
        }
    }
}

/** Motion Overhaul 7.2.1 timing adapted to a live, interruptible rig.
 * Yaw and dip are source pixels, roll is degrees, rise is a shoulder weight.
 * Spring velocity survives a change of intent or outfit. */
private class ReplyGesture {
    private class Channel {
        var x = 0.0
        var velocity = 0.0
        fun step(goal: Double, dt: Double) {
            val d = x - goal
            val w = 23.0
            val slope = velocity + w * d
            val decay = exp(-w * dt)
            x = goal + (d + slope * dt) * decay
            velocity = (velocity - slope * w * dt) * decay
        }
        fun copyFrom(other: Channel) {
            x = other.x
            velocity = other.velocity
        }
    }
    private val horizontal = Channel()
    private val vertical = Channel()
    private val shoulders = Channel()
    val yaw get() = horizontal.x
    val dip get() = vertical.x
    val rise get() = shoulders.x
    val roll get() = -4.2 * rise - 0.14 * abs(yaw)

    fun step(intent: StarAttention, t: Double, dt: Double) {
        var x = 0.0
        var y = 0.0
        var up = 0.0
        when (intent) {
            StarAttention.NOD -> y = at(t, nod)
            StarAttention.SHAKE -> {
                x = at(t, shake)
                y = at(t, chin)
            }
            StarAttention.SHRUG -> {
                up = at(t, shrug)
                y = 5.0 * up
            }
            else -> Unit
        }
        horizontal.step(x, dt)
        vertical.step(y, dt)
        shoulders.step(up, dt)
    }

    fun copyFrom(other: ReplyGesture) {
        horizontal.copyFrom(other.horizontal)
        vertical.copyFrom(other.vertical)
        shoulders.copyFrom(other.shoulders)
    }

    private companion object {
        val nod = doubleArrayOf(0.0,0.0, 0.12,-2.3, 0.34,10.5, 0.61,-2.6, 0.82,1.9, 1.08,0.0)
        val shake = doubleArrayOf(0.0,0.0, 0.033,0.0, 0.343,-12.0, 0.765,10.4, 1.209,-3.5, 1.74,0.0)
        val chin = doubleArrayOf(0.0,0.0, 0.58,4.45, 1.157,-1.76, 1.72,0.0)
        val shrug = doubleArrayOf(0.0,0.0, 0.09,0.0, 0.205,0.135, 0.49,0.99, 0.596,1.0,
            0.78,0.93, 0.956,0.967, 1.135,0.69, 1.4,0.059, 1.51,0.0, 1.65,0.032, 1.85,0.0)
        fun at(time: Double, keys: DoubleArray): Double {
            if (time >= keys[keys.size - 2]) return 0.0
            var i = 2
            while (time > keys[i]) i += 2
            val t = (time - keys[i - 2]) / (keys[i] - keys[i - 2])
            return keys[i - 1] + (keys[i + 1] - keys[i - 1]) * t * t * (3 - 2 * t)
        }
    }
}
