package com.example.rig

import org.json.JSONArray
import org.json.JSONObject

/*
 * Starai's rig as the app reads it (assets/rig/, written by art/starai-rig/tools/export_app_rig.py).
 *
 * One engine for every outfit: [RigShared] (springs, presets, body motion, blinking, talking) is the same for
 * all of them; each outfit brings only its own artwork and its own [RigPose] (layers, pivots, levers, body
 * lines, cloth regions). Adding an outfit is adding a folder under assets/rig/outfits/, never code.
 */

class SpringSpec(val freq: Double, val damping: Double)

class PieceSpec(
    val id: String,
    val spring: SpringSpec,
    val tipSpring: SpringSpec?,
    val cls: String?,
    val inertia: Double,
    val static: Boolean,
)

/** One motion level (full / reduced / off): multipliers on everything that moves. */
data class MotionLevel(
    val amplitude: Double,
    val gusts: Double,
    val shifts: Double,
    val dampingScale: Double,
    val minDamping: Double,
    val breathing: Double,
    val sway: Double,
    val blink: Double,
    val doubleBlinks: Double,
    val talk: Double,
    val secondaryAmplitude: Double,
) {
    /** Straight blend from this level to [o] (k 0..1), so a change of level never jumps. */
    fun mix(o: MotionLevel, k: Double): MotionLevel {
        fun l(a: Double, b: Double) = a + (b - a) * k
        return MotionLevel(
            l(amplitude, o.amplitude), l(gusts, o.gusts), l(shifts, o.shifts), l(dampingScale, o.dampingScale),
            l(minDamping, o.minDamping), l(breathing, o.breathing), l(sway, o.sway), l(blink, o.blink),
            l(doubleBlinks, o.doubleBlinks), l(talk, o.talk), l(secondaryAmplitude, o.secondaryAmplitude),
        )
    }
}

/** When pushes come: [time, strength] pairs for previews, or how to space them at random while live. */
class PushTiming(
    val width: Double,
    val preview: List<DoubleArray>,
    val everySeconds: DoubleArray,
    val strength: DoubleArray,
    val eitherDirection: Boolean,
)

class DriftSpec(val speedHz: DoubleArray, val components: Int)

class PresetSpec(
    val name: String,
    val wind: Boolean,
    /** wind only: [strength, cycles per second, phase] */
    val waves: List<DoubleArray>,
    /** wind: the gusts; idle: the weight shifts */
    val timing: PushTiming,
    val drift: DriftSpec?,
    val response: Map<String, Map<String, Double>>,
    val responseByClass: Map<String, Map<String, Double>>,
) {
    fun responseFor(piece: String, cls: String?): Map<String, Double> {
        val r = response[piece]
        if (!r.isNullOrEmpty()) return r
        return responseByClass[cls] ?: emptyMap()
    }
}

class BreathSpec(
    val periodSeconds: Double,
    val periodVariation: Double,
    val depthVariation: Double,
    val inhaleShare: Double,
    val restShare: Double,
    val torsoLiftPx: Double,
    val shoulderExtraPx: Double,
    val headLiftShare: Double,
)

class SwaySpec(val rollDegrees: Double, val headRollShare: Double)

class BlinkSpec(
    val group: String,
    val steps: List<Pair<String, DoubleArray>>,
    val firstSeconds: DoubleArray,
    val medianSeconds: Double,
    val spread: Double,
    val minSeconds: Double,
    val maxSeconds: Double,
    val doubleChance: Double,
    val doubleGapSeconds: DoubleArray,
)

class TalkSpec(
    val group: String,
    val stepSeconds: DoubleArray,
    val syllable: List<String>,
    val peak: String,
    val ooChance: Double,
    val wideHypeChance: Double,
    val silentBelow: Double,
    val quietBelow: Double,
    val commaPause: DoubleArray,
    val stopPause: DoubleArray,
    val blinkWhileSpeaking: Boolean,
)

class RigShared(
    /** The outfits that have a rig (each a folder under assets/rig/outfits/). */
    val outfits: List<String>,
    /** The part of the canvas every outfit is drawn in (x0, y0, x1, y1): one frame for all, so switching never resizes her. */
    val view: IntArray,
    val substepSeconds: Double,
    val substepsPerFrame: Int,
    val levels: Map<String, MotionLevel>,
    val transitionSeconds: Double,
    val defaultPreset: String,
    val presets: List<PresetSpec>,
    val pieces: Map<String, PieceSpec>,
    val bodyCouplingGain: Double,
    val secondaryCouplingGain: Double,
    val breath: BreathSpec,
    val sway: SwaySpec,
    val headSpring: SpringSpec,
    val blink: BlinkSpec,
    val talk: TalkSpec,
    /** each slow sway's waves by key ("piece:main", "body:sway"): [share, Hz, phase] */
    val drifts: Map<String, List<DoubleArray>>,
    /** the breaths previews use: [period, depth] */
    val previewBreaths: List<DoubleArray>,
) {
    fun preset(name: String) = presets.first { it.name == name }

    companion object {
        fun parse(text: String): RigShared {
            val o = JSONObject(text)
            val levels = o.getJSONObject("motion_levels").let { m ->
                m.keys().asSequence().associateWith { k -> level(m.getJSONObject(k)) }
            }
            val presetsJ = o.getJSONObject("presets")
            val presets = presetsJ.keys().asSequence().map { preset(it, presetsJ.getJSONObject(it)) }.toList()
            val piecesJ = o.getJSONObject("pieces")
            // a piece marked static (e.g. hair_crown_back) has no spring: it only rides on its parent
            val pieces = piecesJ.keys().asSequence().filter { piecesJ.optJSONObject(it)?.has("spring") == true }.associateWith { k ->
                val p = piecesJ.getJSONObject(k)
                PieceSpec(
                    k, spring(p.getJSONObject("spring")), p.optJSONObject("tip_spring")?.let(::spring),
                    p.optString("class").ifEmpty { null }, p.optDouble("inertia", 1.0), p.optBoolean("static", false),
                )
            }
            val body = o.getJSONObject("body")
            val br = body.getJSONObject("breathing")
            val sw = body.getJSONObject("sway")
            val bl = o.getJSONObject("blink")
            val iv = bl.getJSONObject("interval")
            val dbl = bl.getJSONObject("double")
            val tk = o.getJSONObject("talk")
            val vl = tk.getJSONObject("voice_level")
            val pauses = tk.getJSONObject("pauses")
            val drifts = o.getJSONObject("drifts").let { d ->
                d.keys().asSequence().associateWith { k -> rows(d.getJSONArray(k)) }
            }
            return RigShared(
                outfits = o.getJSONArray("outfits").let { a -> (0 until a.length()).map(a::getString) },
                view = o.getJSONArray("view").let { v -> IntArray(4) { v.getInt(it) } },
                substepSeconds = o.getDouble("substep_seconds"),
                substepsPerFrame = o.getInt("substeps_per_30fps_frame"),
                levels = levels,
                transitionSeconds = o.getDouble("transition_seconds"),
                defaultPreset = o.getString("default_preset"),
                presets = presets,
                pieces = pieces,
                bodyCouplingGain = o.getDouble("body_coupling_gain"),
                secondaryCouplingGain = o.getDouble("secondary_coupling_gain"),
                breath = BreathSpec(
                    br.getDouble("period_seconds"), br.getDouble("period_variation"), br.getDouble("depth_variation"),
                    br.getDouble("inhale_share"), br.getDouble("rest_share"), br.getDouble("torso_lift_px"),
                    br.getDouble("shoulder_extra_px"), br.getDouble("head_lift_share"),
                ),
                sway = SwaySpec(sw.getDouble("roll_degrees"), sw.getDouble("head_roll_share")),
                headSpring = spring(body.getJSONObject("head").getJSONObject("spring")),
                blink = BlinkSpec(
                    group = bl.getString("group"),
                    steps = bl.getJSONObject("blink").getJSONArray("steps").let { a ->
                        (0 until a.length()).map { i -> a.getJSONArray(i).let { it.getString(0) to nums(it.getJSONArray(1)) } }
                    },
                    firstSeconds = nums(iv.getJSONArray("first_seconds")),
                    medianSeconds = iv.getDouble("median_seconds"),
                    spread = iv.getDouble("spread"),
                    minSeconds = iv.getDouble("min_seconds"),
                    maxSeconds = iv.getDouble("max_seconds"),
                    doubleChance = dbl.getDouble("chance"),
                    doubleGapSeconds = nums(dbl.getJSONArray("gap_seconds")),
                ),
                talk = TalkSpec(
                    group = tk.getString("group"),
                    stepSeconds = nums(tk.getJSONArray("step_seconds")),
                    syllable = tk.getJSONArray("syllable").let { a -> (0 until a.length()).map(a::getString) },
                    peak = tk.getString("peak"),
                    ooChance = tk.getDouble("oo_chance"),
                    wideHypeChance = tk.getDouble("wide_hype_chance"),
                    silentBelow = vl.getDouble("silent_below"),
                    quietBelow = vl.getDouble("quiet_below"),
                    commaPause = nums(pauses.getJSONArray("comma")),
                    stopPause = nums(pauses.getJSONArray("stop")),
                    blinkWhileSpeaking = tk.optBoolean("blink_while_speaking", false),
                ),
                drifts = drifts,
                previewBreaths = rows(o.getJSONArray("preview_breaths")),
            )
        }

        private fun level(j: JSONObject) = MotionLevel(
            amplitude = j.getDouble("amplitude"), gusts = j.getDouble("gusts"), shifts = j.getDouble("shifts"),
            dampingScale = j.optDouble("damping_scale", 1.0), minDamping = j.optDouble("min_damping", 0.0),
            breathing = j.optDouble("breathing", 1.0), sway = j.optDouble("sway", 1.0), blink = j.optDouble("blink", 1.0),
            doubleBlinks = j.optDouble("double_blinks", 1.0), talk = j.optDouble("talk", 1.0),
            secondaryAmplitude = j.optDouble("secondary_amplitude", 1.0),
        )

        private fun spring(j: JSONObject) = SpringSpec(j.getDouble("freq"), j.getDouble("damping"))

        private fun preset(name: String, j: JSONObject): PresetSpec {
            val d = j.getJSONObject("driver")
            val wind = d.getString("type") == "wind"
            val t = d.getJSONObject(if (wind) "gusts" else "shifts")
            val live = t.getJSONObject("live")
            return PresetSpec(
                name = name,
                wind = wind,
                waves = if (wind) rows(d.getJSONArray("waves")) else emptyList(),
                timing = PushTiming(
                    t.getDouble("width"), rows(t.getJSONArray("preview_schedule")), nums(live.getJSONArray("every_seconds")),
                    nums(live.getJSONArray("strength")), live.optBoolean("either_direction", false),
                ),
                drift = if (wind) null else d.getJSONObject("drift").let { DriftSpec(nums(it.getJSONArray("speed_hz")), it.getInt("components")) },
                response = numberMaps(j.getJSONObject("response")),
                responseByClass = j.optJSONObject("response_by_class")?.let(::numberMaps) ?: emptyMap(),
            )
        }

        /** {name: {key: number}}, skipping notes ("about", "status") and anything that is not a table of numbers. */
        private fun numberMaps(j: JSONObject): Map<String, Map<String, Double>> =
            j.keys().asSequence().mapNotNull { k ->
                val v = j.optJSONObject(k) ?: return@mapNotNull null
                k to v.keys().asSequence().mapNotNull { f -> (v.opt(f) as? Number)?.let { f to it.toDouble() } }.toMap()
            }.toMap()
    }
}

/** What the renderer needs from the motion at one moment (the engine, or a fixed state in tests). */
interface RigMotion {
    /** degrees (cloth regions: px); part "main" or "tip" */
    fun angle(piece: String, part: String = "main"): Double
    val lift: Double
    val extra: Double
    val roll: Double
    val headX: Double
    val headY: Double
    val headRoll: Double
    val faceTurn: Double get() = 0.0
    // Pixel offsets on the source canvas. Preview motions keep the original artwork.
    val browLift: Double get() = 0.0
    val glanceDown: Double get() = 0.0
    val lookX: Double get() = 0.0
    val lidLift: Double get() = 0.0
    val smile: Double get() = 0.0
    val innerBrow: Double get() = 0.0
    /** which art a state group (eyes, mouth) shows now; a layer of that group is drawn only when it is its name */
    fun state(group: String): String?
}

class Bend(val start: Double, val length: Double, val curve: Double)
class TipBend(val from: Double, val curve: Double)

class RigLayer(
    val id: String,
    val file: String,
    /** where the cropped art sits on the canvas: x0, y0, x1, y1 */
    val box: IntArray,
    /** how far beyond its box the art may be drawn once it moves (px) */
    val margin: Int,
    val parent: String?,
    val pivot: DoubleArray?,
    val anchor: DoubleArray?,
    val bend: Bend?,
    val tipBend: TipBend?,
    val rigid: Boolean,
    val stateGroup: String?,
    val stateName: String?,
    val follows: String?,
    val hangsFrom: String?,
    val hangsFromPivot: DoubleArray?,
    /** where the swinging weight sits relative to the pivot (px), measured from the art by the exporter */
    val lever: DoubleArray?,
    val tipLever: DoubleArray?,
) {
    val swings get() = pivot != null && follows == null
}

class BodyLines(
    val neckPoint: DoubleArray,
    val chinY: Double,
    val hairEndY: Double,
    val neckX: DoubleArray,
    val blendPx: Double,
    val sideBlendPx: Double,
    val fullAboveY: Double,
    val stillBelowY: Double,
    val hipPivot: DoubleArray,
    val shoulderPoints: List<DoubleArray>,
    val shoulderRadius: Double,
)

class ClothRegion(
    val id: String,
    val fromY: Double,
    val toY: Double,
    /** rows below this one keep its ramp (a cuff moves as one block); null: none */
    val rigidRow: Double?,
    val sign: Double,
    val softStart: Double,
)

/** Cloth regions inside the body art (the coat), with their data textures (see export_app_rig.export_cloth). */
class ClothSpec(val box: IntArray, val masks: String, val runs: String, val regions: List<ClothRegion>) {
    val width get() = box[2] - box[0]
    val height get() = box[3] - box[1]
}

class RigPose(
    val outfit: String,
    val canvasW: Int,
    val canvasH: Int,
    val layers: List<RigLayer>,
    val body: BodyLines,
    val cloth: ClothSpec?,
) {
    companion object {
        fun parse(text: String): RigPose {
            val o = JSONObject(text)
            val canvas = o.getJSONArray("canvas")
            val la = o.getJSONArray("layers")
            val layers = (0 until la.length()).map { i ->
                val l = la.getJSONObject(i)
                val st = l.optJSONArray("state")
                RigLayer(
                    id = l.getString("id"),
                    file = l.getString("file"),
                    box = l.getJSONArray("box").let { b -> IntArray(4) { b.getInt(it) } },
                    margin = l.optInt("margin", 8),
                    parent = l.optString("parent").ifEmpty { null },
                    pivot = l.optJSONArray("pivot")?.let(::nums),
                    anchor = (l.optJSONArray("anchor") ?: l.optJSONArray("pivot"))?.let(::nums),
                    bend = l.optJSONObject("bend")?.let { Bend(it.getDouble("start"), it.getDouble("length"), it.optDouble("curve", 1.5)) },
                    tipBend = l.optJSONObject("tip_bend")?.let { TipBend(it.getDouble("from"), it.optDouble("curve", 1.5)) },
                    rigid = l.optBoolean("rigid", false),
                    stateGroup = st?.getString(0),
                    stateName = st?.getString(1),
                    follows = l.optString("follows").ifEmpty { null },
                    hangsFrom = l.optString("hangs_from").ifEmpty { null },
                    hangsFromPivot = l.optJSONArray("hangs_from_pivot")?.let(::nums),
                    lever = l.optJSONArray("lever")?.let(::nums),
                    tipLever = l.optJSONArray("tip_lever")?.let(::nums),
                )
            }
            val b = o.getJSONObject("body")
            val hb = b.getJSONObject("head")
            val tb = b.getJSONObject("torso")
            val sb = b.getJSONObject("shoulders")
            val cl = o.optJSONObject("cloth")
            return RigPose(
                outfit = o.getString("outfit"),
                canvasW = canvas.getInt(0),
                canvasH = canvas.getInt(1),
                layers = layers,
                body = BodyLines(
                    neckPoint = nums(hb.getJSONArray("neck_point")),
                    chinY = hb.getDouble("chin_y"),
                    hairEndY = hb.getDouble("hair_end_y"),
                    neckX = nums(hb.getJSONArray("neck_x")),
                    blendPx = hb.getDouble("blend_px"),
                    sideBlendPx = hb.optDouble("side_blend_px", 40.0),
                    fullAboveY = tb.getDouble("full_above_y"),
                    stillBelowY = tb.getDouble("still_below_y"),
                    hipPivot = nums(tb.getJSONArray("hip_pivot")),
                    shoulderPoints = rows(sb.getJSONArray("points")),
                    shoulderRadius = sb.getDouble("radius_px"),
                ),
                cloth = cl?.let { c ->
                    val ra = c.getJSONArray("regions")
                    ClothSpec(
                        c.getJSONArray("box").let { bx -> IntArray(4) { bx.getInt(it) } },
                        c.getString("masks"),
                        c.getString("runs"),
                        (0 until ra.length()).map { i ->
                            val r = ra.getJSONObject(i)
                            ClothRegion(
                                r.getString("id"), r.getDouble("from_y"), r.getDouble("to_y"),
                                if (r.has("rigid_row")) r.getDouble("rigid_row") else null,
                                r.optDouble("sign", -1.0), r.optDouble("soft_start", 0.15),
                            )
                        },
                    )
                },
            )
        }
    }
}

internal fun nums(a: JSONArray) = DoubleArray(a.length()) { a.getDouble(it) }
internal fun rows(a: JSONArray) = (0 until a.length()).map { nums(a.getJSONArray(it)) }
