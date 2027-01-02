package com.example.ui.screens

import kotlin.math.PI
import kotlin.math.sin

/** Pure choreography in a 640 x 366 stage. Artwork is a separate, local 3 x 3 sheet.
 * Keep the landing pose meaningful even if system animations are disabled. */
internal object StickerMotion {
    const val duration = 1850
    data class Layer(
        val actor: String, val row: Int, val x: Float, val feet: Float, val scale: Float,
        val tilt: Float = 0f, val mirror: Boolean = false, val squash: Float = 1f
    )
    data class Prop(val shape: String, val x: Float, val y: Float, val size: Float, val tilt: Float = 0f)

    fun frame(beat: StickerBeat, fraction: Float, draw: (Layer) -> Unit, prop: (Prop) -> Unit) {
        val t = fraction.coerceIn(0f, 1f)
        fun ease(a: Float, b: Float): Float {
            val u = ((t - a) / (b - a)).coerceIn(0f, 1f)
            return u*u*(3f-2f*u)
        }
        fun hop(a: Float, b: Float) = sin(PI * ease(a, b)).toFloat()
        fun arc(x: Float, end: Float, u: Float) = x + (end - x) * u
        val who = beat.sender
        val from = beat.partner
        fun actor(name: String, x: Float, row: Int = 0, lift: Float = 0f,
                  lean: Float = 0f, size: Float = .70f, squash: Float = 1f) {
            val mirror = if (row == 1) x < 320f && name != "Nova"
                else row == 0 && ((x < 320f) == (name == "Grok"))
            draw(Layer(name, row, x, 329f - lift, size, lean, mirror, squash))
        }
        fun burst(x: Float, y: Float, at: Float, hearts: Boolean = false) {
            val u = ease(at, at + .43f)
            if (u <= 0f || u >= 1f) return
            for (i in 0..7) {
                val angle = i * PI / 4
                val radius = u * (if (i % 2 == 0) 124 else 94)
                prop(Prop(if (hearts) "heart" else "star", x + radius * kotlin.math.cos(angle).toFloat(),
                    y + radius * .69f * sin(angle).toFloat(), 14f * (1f - u*u), u * 175f))
            }
        }
        if (from == null) {
            val up = hop(0f, .4f)
            actor(who, 320f, lift = up*25, lean = -7*up)
            when (beat.move) {
                StickerMove.HEART -> prop(Prop("heart", 414f, 163f - 48f*ease(.09f,.65f), 26f))
                StickerMove.PHOTO -> prop(Prop("photo", 320f, 185f, 1f))
                else -> prop(Prop("star", 426f, 145f, 14 + up*5, up*50))
            }
            return
        }
        when (beat.move) {
            StickerMove.FIVE -> {
                val press = ease(.09f,.32f) - ease(.41f,.68f)
                val up = 26*hop(.12f,.59f) + 16*hop(.63f,.91f)
                val row = if (t < .51f) 0 else 2
                val x = 178f + 65*press
                actor(from, x, row, up, 3*press)
                actor(who, 640f-x, row, up, -3*press)
                burst(320f, 149f, .31f)
                if (t > .62f) prop(Prop("star",320f,136f,14*ease(.62f,.88f)))
            }
            StickerMove.HEART, StickerMove.CATCH -> {
                val fly = ease(.15f,.66f)
                actor(from, 177f, if (t > .43f) 2 else 0, 17*hop(.03f,.33f))
                actor(who, 463f, if (t < .29f) 0 else if (t < .62f) 1 else 2, 22*hop(.53f,.84f))
                prop(Prop("heart", arc(236f, 383f, fly), 173f-103*hop(.15f,.66f), 19 + fly*13))
                burst(388f,153f,.58f,true)
            }
            StickerMove.JOIN, StickerMove.PHOTO -> {
                val join = ease(.08f,.45f)
                val offset = if (beat.third != null) 91f else 0f
                val size = if (beat.third != null) .57f else .65f
                beat.third?.let { actor(it, 121f, 2, size = size) }
                actor(from, 216f+offset, if (t > .4f) 2 else 0, lean = 4f, size = size)
                actor(who, 435f+offset, lift = (join-1)*310 + 17*hop(.31f,.6f), lean = -6f, size = size)
                prop(Prop("photo",320f,185f,1f))
                burst(320f,104f,.49f,true)
            }
            StickerMove.PAT -> {
                val close = ease(.03f,.32f)-ease(.73f,.98f)
                val tap = hop(.29f,.48f)+hop(.52f,.73f)
                actor(from,181f+18*close, if (t>.25f) 2 else 0, squash = 1f-.34f*close-.04f*tap)
                actor(who,460f-119*close, if (close>.35f) 1 else 0, 61*close-10*tap,
                    -15*close, .70f-.06f*close)
                burst(196f,132f,.39f,true)
                if (t > .7f) prop(Prop("heart",319f,129f,18*ease(.7f,1f)))
            }
            StickerMove.STEAL -> {
                val three = beat.third != null
                val z = if (three) .58f else .70f
                val reach = if (three) 0f else ease(.06f,.33f) - ease(.45f,.7f)
                val start = if (three) 318f else 179f
                val end = if (three) 517f else 461f
                val fly = ease(.37f,.76f)
                beat.third?.let { actor(it,119f,1,size = z) }
                actor(from, start, if (three) 2 else if (t>.37f) 1 else 0, size = z, squash = 1f-.26f*reach)
                actor(who, end-102*reach, if (reach>.32f) 1 else if (t>.49f) 2 else 0,
                    48*reach+12*hop(.7f,.92f), -14*reach, z-.05f*reach)
                if (three || t>.37f) prop(Prop("hat",arc(start,end,fly),
                    329f-300*z+52*reach*(1-fly)-67*hop(.37f,.76f)-12*hop(.7f,.92f),1.08f*z,14*hop(.37f,.76f)))
                burst(end,119f,.67f)
            }
            StickerMove.RETURN -> {
                val three = beat.third != null
                val z = if (three) .58f else .70f
                val dest = if (three) 120f else 180f
                val start = 640f-dest
                val fly = ease(.18f,.68f)
                actor(who,dest,if (t<.68f) 1 else 2,16*hop(.68f,.98f),size = z)
                beat.third?.let { actor(it,320f,2,size = z) }
                actor(from,start,2,17*hop(.06f,.31f),size = z)
                if (t<.68f) prop(Prop("hat",arc(start,dest,fly),329f-300*z-58*hop(.18f,.68f),1.08f*z,-15*hop(.18f,.68f)))
                burst(dest,120f,.63f,true)
            }
        }
    }
}
