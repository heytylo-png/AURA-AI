package com.example.rig

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES30
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * One outfit's art, decoded (off the GL thread) and ready to upload. The cloth data (if any) is raw RGBA bytes:
 * [clothMasks] one row per cloth-box row, [clothRuns] the regions' rows stacked (see export_app_rig.export_cloth).
 */
class RigArt(val pose: RigPose, val layers: Map<String, Bitmap>, val clothMasks: ByteBuffer?, val clothRuns: ByteBuffer?) {
    // Precompute in source pixels on the art loader thread. Channels are brow,
    // iris, lid, and inner brow (mouth corner below y=340). Edges are zero.
    val faceMask = ByteBuffer.allocateDirect(256 * 224 * 4).apply {
        val coat = pose.outfit == "painter_coat"
        fun smooth(lo: Double, hi: Double, v: Double): Double {
            val t = ((v - lo) / (hi - lo)).coerceIn(0.0, 1.0)
            return t * t * (3 - 2 * t)
        }
        fun fall(a: Double, b: Double, v: Double) = 1 - smooth(a, b, kotlin.math.abs(v))
        fun channel(v: Double) { put((255 * v + 0.5).toInt().toByte()) }
        for (y in 202..425) for (x in 392..647) {
            val right = x > 520
            val dx = x - if (right) (if (coat) 585.0 else 576.0) else (if (coat) 464.0 else 466.0)
            val dy = y - (if (right) 279 else 290) - (if (coat) 19 else 0) - dx * (if (right) -0.30 else 0.14)
            val brow = fall(23.0, 48.0, dx) * fall(7.0, 21.0, dy + 36)
            channel(brow * (if (right) 1.0 else 0.45))
            channel(fall(10.0, 21.0, dx) * fall(4.0, 14.0, dy))
            channel(fall(20.0, 47.0, dx) * fall(4.0, 17.0, dy + 13))
            if (y < 340) {
                channel(brow * smooth(-12.0, 24.0, if (right) -dx else dx))
            } else {
                val lip = x - if (coat) 530.0 else 527.0
                channel(smooth(-2.0, 14.0, lip) * fall(16.0, 30.0, lip) *
                    fall(6.0, 16.0, y - if (coat) 390.0 else 364.0))
            }
        }
        rewind()
    }

    fun recycle() {
        layers.values.forEach(Bitmap::recycle)
    }

    companion object {
        fun load(assets: AssetManager, outfit: String): RigArt {
            val pose = RigAssets.pose(assets, outfit)
            fun decode(path: String, premultiplied: Boolean): Bitmap = assets.open(path).use { s ->
                BitmapFactory.decodeStream(s, null, BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inScaled = false
                    inPremultiplied = premultiplied
                }) ?: error("can't decode $path")
            }
            val layers = pose.layers.associate { it.id to decode(RigAssets.layerPath(outfit, it), true) }
            val dir = "${RigAssets.ROOT}/outfits/$outfit"
            val cloth = pose.cloth
            fun raw(path: String, bytes: Int): ByteBuffer {
                val data = java.util.zip.InflaterInputStream(assets.open(path)).use { it.readBytes() }
                check(data.size == bytes) { "$path: ${data.size} bytes, expected $bytes" }
                return ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder()).put(data).also { it.position(0) }
            }
            if (cloth == null) return RigArt(pose, layers, null, null)
            val stride = cloth.width * cloth.height * 4
            val masks = raw("$dir/${cloth.masks}", stride)
            val runs = raw("$dir/${cloth.runs}", stride * cloth.regions.size)
            // Pack the first covering region's run into the spare GBA channels.
            // Its bit is the lowest set bit, matching the shader's front-to-back loop.
            // A stationary owner blocks the pixel before gap filling can occur.
            for (p in 0 until stride step 4) {
                val bits = masks.get(p).toInt() and 127
                if (bits == 0) continue
                val q = Integer.numberOfTrailingZeros(bits) * stride + p
                masks.put(p + 1, runs.get(q))
                masks.put(p + 2, runs.get(q + 1))
                masks.put(p + 3, runs.get(q + 2))
            }
            return RigArt(pose, layers, masks, runs)
        }
    }
}

/** An outfit's art on the GPU. Made and used on the GL thread only. */
class RigGlOutfit(art: RigArt) {
    val pose = art.pose
    val textures = IntArray(pose.layers.size)
    val faceMask = dataTexture(art.faceMask, 256, 224).also {
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
    }
    var clothMask = 0
    var clothRuns = 0
    private var mipmapped = true
    /** each layer's quad (canvas px): x0, y0, x1, y1 as a triangle strip, packed in one buffer */
    val vbo: Int

    init {
        GLES30.glGenTextures(textures.size, textures, 0)
        pose.layers.forEachIndexed { i, l ->
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[i])
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, art.layers.getValue(l.id), 0)   // premultiplied, as decoded
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        }
        val cloth = pose.cloth
        if (cloth != null && art.clothMasks != null && art.clothRuns != null) {
            clothMask = dataTexture(art.clothMasks, cloth.width, cloth.height)
            clothRuns = dataTexture(art.clothRuns, cloth.width, cloth.height * cloth.regions.size)
        }
        val W = pose.canvasW
        val H = pose.canvasH
        val v = FloatArray(pose.layers.size * 8)
        pose.layers.forEachIndexed { i, l ->
            val m = l.margin
            val x0 = (l.box[0] - m).coerceAtLeast(0).toFloat()
            val y0 = (l.box[1] - m).coerceAtLeast(0).toFloat()
            val x1 = (l.box[2] + m).coerceAtMost(W).toFloat()
            val y1 = (l.box[3] + m).coerceAtMost(H).toFloat()
            floatArrayOf(x0, y0, x1, y0, x0, y1, x1, y1).copyInto(v, i * 8)
        }
        val ids = IntArray(1)
        GLES30.glGenBuffers(1, ids, 0)
        vbo = ids[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        val buf = ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(v).also { it.position(0) }
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, v.size * 4, buf, GLES30.GL_STATIC_DRAW)
    }

    /** Exact sampling at full size (what the parity test checks); mipmaps when she is drawn smaller. */
    fun useMipmaps(on: Boolean) {
        if (on == mipmapped) return
        mipmapped = on
        for (t in textures) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER,
                if (on) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR)
        }
    }

    private fun dataTexture(bytes: ByteBuffer, w: Int, h: Int): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        // data, not a picture: the bytes go up exactly as exported (never premultiplied, never filtered)
        bytes.position(0)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bytes)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    fun release() {
        GLES30.glDeleteTextures(1, intArrayOf(faceMask), 0)
        GLES30.glDeleteTextures(textures.size, textures, 0)
        if (clothMask != 0) GLES30.glDeleteTextures(2, intArrayOf(clothMask, clothRuns), 0)
        GLES30.glDeleteBuffers(1, intArrayOf(vbo), 0)
    }
}

/**
 * Draws Starai with OpenGL ES 3.0: one quad per layer in draw order, each pixel mapped back into the layer's
 * art by [RigShaders.LAYER_FRAG]. Made and used on the GL thread only.
 */
class RigGlRenderer {
    private val layerProgram = program(RigShaders.LAYER_VERT, RigShaders.LAYER_FRAG)
    private val blitProgram = program(RigShaders.BLIT_VERT, RigShaders.BLIT_FRAG)
    private val u = HashMap<String, Int>()
    private val vao: Int
    private val blitVbo: Int
    private val fbo = IntArray(2)
    private val fboTex = IntArray(2)
    private var fboW = 0
    private var fboH = 0

    init {
        val ids = IntArray(1)
        GLES30.glGenVertexArrays(1, ids, 0)
        vao = ids[0]
        GLES30.glGenBuffers(1, ids, 0)
        blitVbo = ids[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, blitVbo)
        val quad = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        val buf = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().put(quad).also { it.position(0) }
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, 32, buf, GLES30.GL_STATIC_DRAW)
    }

    private fun loc(name: String) = u.getOrPut(name) { GLES30.glGetUniformLocation(layerProgram, name) }

    /**
     * Draws [outfit] in [motion] into the bound framebuffer ([width] x [height] px), the canvas rect [view] scaled
     * to fit and centred; [alpha] fades the whole figure. Returns the scale (screen px per canvas px).
     */
    fun draw(outfit: RigGlOutfit, motion: RigMotion, view: IntArray, width: Int, height: Int, alpha: Float = 1f): Float {
        val vw = (view[2] - view[0]).toFloat()
        val vh = (view[3] - view[1]).toFloat()
        val s = min(width / vw, height / vh)
        val ox = (width - vw * s) / 2f - view[0] * s
        val oy = (height - vh * s) / 2f - view[1] * s
        outfit.useMipmaps(s < 0.95f)
        GLES30.glUseProgram(layerProgram)
        GLES30.glUniform4f(loc("uView"), 2f * s / width, -2f * s / height, 2f * ox / width - 1f, 1f - 2f * oy / height)
        GLES30.glUniform1f(loc("uAlpha"), alpha)
        GLES30.glUniform1i(loc("uTex"), 0)
        GLES30.glUniform1i(loc("uClothMask"), 1)
        val b = outfit.pose.body
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, outfit.faceMask)
        GLES30.glUniform1i(loc("uFace"), 2)
        val known = outfit.pose.outfit == "painter_coat" || outfit.pose.outfit == "cardigan"
        val k = if (known) 1f else 0f
        GLES30.glUniform4f(loc("uExpression"), motion.browLift.toFloat() * k,
            -motion.glanceDown.toFloat() * k, motion.lidLift.toFloat() * k, motion.innerBrow.toFloat() * k)
        GLES30.glUniform1f(loc("uLookX"), motion.lookX.toFloat() * k)
        GLES30.glUniform1f(loc("uSmile"), motion.smile.toFloat() * k)
        GLES30.glUniform1f(loc("uFaceTurn"), motion.faceTurn.toFloat())
        GLES30.glUniform3f(loc("uHead"), motion.headX.toFloat(), motion.headY.toFloat(), motion.headRoll.toFloat())
        GLES30.glUniform2f(loc("uNeck"), b.neckPoint[0].toFloat(), b.neckPoint[1].toFloat())
        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, outfit.vbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)    // premultiplied
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)

        outfit.pose.layers.forEachIndexed { i, l ->
            if (l.stateGroup != null && motion.state(l.stateGroup) != l.stateName) return@forEachIndexed
            val isBody = l.id == "body"
            GLES30.glUniform1i(loc("uBody"), if (isBody) 1 else 0)
            GLES30.glUniform4f(loc("uBox"), l.box[0].toFloat(), l.box[1].toFloat(),
                (l.box[2] - l.box[0]).toFloat(), (l.box[3] - l.box[1]).toFloat())
            if (isBody) bodyUniforms(outfit, motion) else layerUniforms(outfit, l, motion)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, outfit.textures[i])
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, i * 4, 4)
        }
        GLES30.glBindVertexArray(0)
        return s
    }

    private fun layerUniforms(outfit: RigGlOutfit, l: RigLayer, m: RigMotion) {
        GLES30.glUniform1i(loc("uClothN"), 0)
        when (l.parent) {
            "head" -> GLES30.glUniform1i(loc("uParent"), 1)
            "torso" -> {
                GLES30.glUniform1i(loc("uParent"), 2)
                val a = l.anchor ?: l.pivot!!
                val (dx, dy) = torsoShift(outfit.pose.body, m, a[0], a[1])
                GLES30.glUniform2f(loc("uTorso"), dx.toFloat(), dy.toFloat())
            }
            else -> GLES30.glUniform1i(loc("uParent"), 0)
        }
        val hang = l.hangsFrom
        if (hang != null && l.hangsFromPivot != null) {
            GLES30.glUniform4f(loc("uCarry"), l.hangsFromPivot[0].toFloat(), l.hangsFromPivot[1].toFloat(),
                Math.toRadians(m.angle(hang, "main")).toFloat(), 1f)
        } else {
            GLES30.glUniform4f(loc("uCarry"), 0f, 0f, 0f, 0f)
        }
        val pivot = l.pivot
        if (pivot == null) {
            GLES30.glUniform1i(loc("uSwing"), 0)
            return
        }
        val id = l.follows ?: l.id
        GLES30.glUniform1i(loc("uSwing"), if (l.rigid) 2 else 1)
        GLES30.glUniform2f(loc("uPivot"), pivot[0].toFloat(), pivot[1].toFloat())
        GLES30.glUniform2f(loc("uAngle"), Math.toRadians(m.angle(id, "main")).toFloat(), Math.toRadians(m.angle(id, "tip")).toFloat())
        val bend = l.bend
        GLES30.glUniform3f(loc("uBend"), (bend?.start ?: 0.0).toFloat(), (bend?.length ?: 1.0).toFloat(), (bend?.curve ?: 1.5).toFloat())
        val tip = l.tipBend
        GLES30.glUniform3f(loc("uTip"), (tip?.from ?: 0.0).toFloat(), (tip?.curve ?: 1.5).toFloat(), if (tip != null) 1f else 0f)
    }

    private fun bodyUniforms(outfit: RigGlOutfit, m: RigMotion) {
        val b = outfit.pose.body
        GLES30.glUniform4f(loc("uHeadLine"), b.neckX[0].toFloat(), b.neckX[1].toFloat(), b.chinY.toFloat(), b.hairEndY.toFloat())
        GLES30.glUniform2f(loc("uBlend"), b.blendPx.toFloat(), b.sideBlendPx.toFloat())
        GLES30.glUniform2f(loc("uTorsoY"), b.fullAboveY.toFloat(), b.stillBelowY.toFloat())
        GLES30.glUniform2f(loc("uHip"), b.hipPivot[0].toFloat(), b.hipPivot[1].toFloat())
        val p = b.shoulderPoints
        GLES30.glUniform4f(loc("uShoulders"), p[0][0].toFloat(), p[0][1].toFloat(), p[1][0].toFloat(), p[1][1].toFloat())
        GLES30.glUniform1f(loc("uShoulderR"), b.shoulderRadius.toFloat())
        GLES30.glUniform3f(loc("uBreath"), m.roll.toFloat(), m.lift.toFloat(), m.extra.toFloat())
        val c = outfit.pose.cloth
        if (c == null || outfit.clothMask == 0) {
            GLES30.glUniform1i(loc("uClothN"), 0)
            return
        }
        val n = c.regions.size
        GLES30.glUniform1i(loc("uClothN"), n)
        GLES30.glUniform4i(loc("uClothBox"), c.box[0], c.box[1], c.box[2] - c.box[0], c.box[3] - c.box[1])
        // one element at a time, each by its own name: the most portable way to fill uniform arrays
        // (the emulator's GL translation drops the later elements of a whole-array upload)
        c.regions.forEachIndexed { i, r ->
            GLES30.glUniform1f(loc("uClothV[$i]"), (m.angle(r.id, "main") * r.sign).toFloat())
            GLES30.glUniform1f(loc("uClothFrom[$i]"), r.fromY.toFloat())
            GLES30.glUniform1f(loc("uClothTo[$i]"), r.toY.toFloat())
            GLES30.glUniform1f(loc("uClothSoft[$i]"), r.softStart.toFloat())
            GLES30.glUniform1f(loc("uClothRigid[$i]"), (r.rigidRow ?: 1e9).toFloat())
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, outfit.clothMask)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    /** Two outfits cross-fading: [from] at 1-k, [to] at k, each drawn whole first so they never show through each other. */
    fun drawCrossFade(
        from: RigGlOutfit, fromMotion: RigMotion, to: RigGlOutfit, toMotion: RigMotion,
        view: IntArray, width: Int, height: Int, k: Float, target: Int = 0,
    ) {
        ensureFbos(width, height)
        for ((i, pair) in listOf(from to fromMotion, to to toMotion).withIndex()) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[i])
            GLES30.glViewport(0, 0, width, height)
            GLES30.glClearColor(0f, 0f, 0f, 0f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
            draw(pair.first, pair.second, view, width, height)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glUseProgram(blitProgram)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboTex[0])
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboTex[1])
        GLES30.glUniform1i(GLES30.glGetUniformLocation(blitProgram, "uFrom"), 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(blitProgram, "uTo"), 1)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(blitProgram, "uK"), k)
        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, blitVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    private fun ensureFbos(w: Int, h: Int) {
        if (w == fboW && h == fboH && fbo[0] != 0) return
        releaseFbos()
        GLES30.glGenFramebuffers(2, fbo, 0)
        GLES30.glGenTextures(2, fboTex, 0)
        for (i in 0..1) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboTex[i])
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[i])
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, fboTex[i], 0)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        fboW = w
        fboH = h
    }

    private fun releaseFbos() {
        if (fbo[0] != 0) {
            GLES30.glDeleteFramebuffers(2, fbo, 0)
            GLES30.glDeleteTextures(2, fboTex, 0)
            fbo.fill(0); fboTex.fill(0)
        }
    }

    fun release() {
        releaseFbos()
        GLES30.glDeleteProgram(layerProgram)
        GLES30.glDeleteProgram(blitProgram)
        GLES30.glDeleteBuffers(1, intArrayOf(blitVbo), 0)
        GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
    }

    companion object {
        private fun shader(type: Int, src: String): Int {
            val s = GLES30.glCreateShader(type)
            GLES30.glShaderSource(s, src)
            GLES30.glCompileShader(s)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) {
                val log = GLES30.glGetShaderInfoLog(s)
                GLES30.glDeleteShader(s)
                throw IllegalStateException("rig shader didn't compile: $log")
            }
            return s
        }

        fun program(vert: String, frag: String): Int {
            val p = GLES30.glCreateProgram()
            GLES30.glAttachShader(p, shader(GLES30.GL_VERTEX_SHADER, vert))
            GLES30.glAttachShader(p, shader(GLES30.GL_FRAGMENT_SHADER, frag))
            GLES30.glBindAttribLocation(p, 0, "aPos")
            GLES30.glLinkProgram(p)
            val ok = IntArray(1)
            GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
            if (ok[0] == 0) throw IllegalStateException("rig shader didn't link: ${GLES30.glGetProgramInfoLog(p)}")
            return p
        }
    }
}

/** render_rig.torso_shift: how far the torso carries the point (x, y) now (px), for layers riding on it. */
fun torsoShift(b: BodyLines, m: RigMotion, x: Double, y: Double): Pair<Double, Double> {
    val k = ((y - b.fullAboveY) / (b.stillBelowY - b.fullAboveY)).coerceIn(0.0, 1.0)
    val t = 1 - k * k * (3 - 2 * k)
    var s = 0.0
    val r = b.shoulderRadius
    for (p in b.shoulderPoints) s += exp(-((x - p[0]) * (x - p[0]) + (y - p[1]) * (y - p[1])) / (2 * r * r))
    s = min(s, 1.0) * t
    val c1 = cos(m.roll) - 1.0
    val s1 = sin(m.roll)
    val dx = x - b.hipPivot[0]
    val dy = y - b.hipPivot[1]
    return t * (c1 * dx - s1 * dy) to t * (s1 * dx + c1 * dy) - t * m.lift - s * m.extra
}
